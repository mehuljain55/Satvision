package com.satvision.locationservice.etl;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.satvision.locationservice.config.SatVisionProperties;
import com.satvision.locationservice.config.SatVisionProperties.GroupDef;
import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.dto.Responses.GroupSummary;
import com.satvision.locationservice.repository.RedisKeys;
import com.satvision.locationservice.repository.SatelliteRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * ETL pipeline: Extract (CelesTrak or the bundled fallback), Transform (parse, validate, derive elements,
 * merge groups), Load (Redis entities, groups, search index, catalogue version).
 *
 * Runs on startup (in the background) and on a cron schedule; it can also be triggered from
 * {@code POST /api/etl/run}. A Redis lock stops two instances from running it at the same time.
 * If a group fails to download, its previous data is kept. If there is no previous data, the bundled sample is loaded.
 */
@Service
public class EtlService {

    private static final Logger log = LoggerFactory.getLogger(EtlService.class);

    private final CelesTrakClient client;
    private final SatelliteRepository repo;
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final SatVisionProperties props;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public EtlService(CelesTrakClient client, SatelliteRepository repo, StringRedisTemplate redis, JsonMapper json,
            SatVisionProperties props) {
        this.client = client;
        this.repo = repo;
        this.redis = redis;
        this.json = json;
        this.props = props;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        if (!props.etl().runOnStartup()) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                run("startup");
            } catch (RuntimeException e) {
                log.error("Startup ETL failed: {}", e.getMessage());
            }
        }, "etl-startup");
        t.setDaemon(true);
        t.start();
    }

    @Scheduled(cron = "${satvision.etl.cron}")
    public void scheduled() {
        try {
            run("schedule");
        } catch (RuntimeException e) {
            log.error("Scheduled ETL failed: {}", e.getMessage());
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    public EtlReport run(String trigger) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("ETL already running in this instance");
        }
        String runId = UUID.randomUUID().toString().substring(0, 8);
        Boolean locked = redis.opsForValue().setIfAbsent(RedisKeys.ETL_LOCK, runId, Duration.ofMinutes(10));
        if (!Boolean.TRUE.equals(locked)) {
            running.set(false);
            throw new IllegalStateException("ETL already running in another instance");
        }
        try {
            return doRun(runId, trigger);
        } finally {
            if (runId.equals(redis.opsForValue().get(RedisKeys.ETL_LOCK))) {
                redis.delete(RedisKeys.ETL_LOCK);
            }
            running.set(false);
        }
    }

    private EtlReport doRun(String runId, String trigger) {
        Instant started = Instant.now();
        log.info("ETL {} started (trigger: {})", runId, trigger);

        Map<Integer, Satellite> merged = new HashMap<>();
        Map<String, Set<Integer>> membership = new LinkedHashMap<>();
        Map<String, String> sources = new HashMap<>();
        List<EtlReport.GroupResult> results = new ArrayList<>();

        for (GroupDef g : props.source().groups()) {
            // ---- Extract + Transform ----
            TleParser.ParseResult parsed = null;
            String source;
            String message = "ok";
            try {
                parsed = TleParser.parse(client.fetchGroup(g.id()), g.id(), started);
                if (parsed.satellites().isEmpty()) {
                    throw new IllegalStateException("source returned no valid TLEs");
                }
                source = "celestrak";
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                message = e.getMessage();
                log.warn("ETL {}: group {} fetch failed: {}", runId, g.id(), message);
                parsed = null;
                if (repo.groupExists(g.id())) {
                    source = "kept";
                } else if (props.etl().useFallbackWhenEmpty() && client.fallbackGroup(g.id()).isPresent()) {
                    parsed = TleParser.parse(client.fallbackGroup(g.id()).get(), g.id(), started);
                    source = "fallback";
                } else {
                    source = "failed";
                }
            }

            if (parsed != null) {
                Set<Integer> ids = new HashSet<>();
                for (Satellite s : parsed.satellites()) {
                    merge(merged, s);
                    ids.add(s.noradId());
                }
                membership.put(g.id(), ids);
                results.add(new EtlReport.GroupResult(g.id(), source, parsed.fetched(), ids.size(),
                        parsed.rejected(), message));
            } else if ("kept".equals(source)) {
                Set<Integer> ids = repo.groupIds(g.id());
                repo.findAllById(ids).forEach(s -> merge(merged, s));
                membership.put(g.id(), ids);
                results.add(new EtlReport.GroupResult(g.id(), source, 0, ids.size(), 0,
                        "kept previous data: " + message));
            } else {
                results.add(new EtlReport.GroupResult(g.id(), source, 0, 0, 0, message));
            }
            sources.put(g.id(), source);
        }

        // ---- Load ----
        repo.saveAll(merged.values(), props.etl().entityTtl());
        Instant now = Instant.now();
        for (GroupDef g : props.source().groups()) {
            Set<Integer> ids = membership.get(g.id());
            if (ids == null) {
                continue;
            }
            if (!"kept".equals(sources.get(g.id()))) {
                repo.replaceGroup(g.id(), ids);
            }
            repo.saveGroupSummary(new GroupSummary(g.id(), g.label(), g.color(), ids.size(), now,
                    sources.get(g.id())));
        }
        repo.rebuildNameIndex(merged.values());
        repo.bumpCatalogVersion();

        boolean anyFailed = results.stream().anyMatch(r -> "failed".equals(r.source()));
        boolean anyDegraded = results.stream().anyMatch(r -> !"celestrak".equals(r.source()));
        String status = anyFailed ? "PARTIAL" : anyDegraded ? "DEGRADED" : "OK";
        EtlReport report = new EtlReport(runId, started, Instant.now(), status, merged.size(), results);
        redis.opsForValue().set(RedisKeys.ETL_LAST, json.writeValueAsString(report));
        log.info("ETL {} finished: {} satellites, status {}", runId, merged.size(), status);
        return report;
    }

    private static void merge(Map<Integer, Satellite> merged, Satellite s) {
        merged.merge(s.noradId(), s, (a, b) -> {
            Set<String> groups = new HashSet<>(a.groups());
            groups.addAll(b.groups());
            Satellite newer = b.tleEpoch().isAfter(a.tleEpoch()) ? b : a;
            return newer.withGroups(Set.copyOf(groups));
        });
    }

    public EtlReport lastReport() {
        String v = redis.opsForValue().get(RedisKeys.ETL_LAST);
        return v == null ? null : json.readValue(v, EtlReport.class);
    }
}
