package com.satvision.locationservice.repository;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Repository;

import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.dto.Responses.GroupSummary;

import tools.jackson.databind.json.JsonMapper;

/** Satellite entities, group membership and the name search index in Redis. */
@Repository
public class SatelliteRepository {

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public SatelliteRepository(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    // ---- entities -------------------------------------------------------------------------------------------

    public void saveAll(Collection<Satellite> sats, Duration ttl) {
        redis.executePipelined((RedisCallback<Object>) conn -> {
            for (Satellite s : sats) {
                conn.stringCommands().setEx(bytes(RedisKeys.sat(s.noradId())), ttl.toSeconds(),
                        bytes(json.writeValueAsString(s)));
            }
            return null;
        });
    }

    public Optional<Satellite> findById(int id) {
        String v = redis.opsForValue().get(RedisKeys.sat(id));
        return Optional.ofNullable(v).map(this::read);
    }

    /** Entities for the given ids, in the same order; ids with no entity are skipped. */
    public List<Satellite> findAllById(Collection<Integer> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<String> keys = ids.stream().map(RedisKeys::sat).toList();
        List<String> values = new ArrayList<>(keys.size());
        for (int i = 0; i < keys.size(); i += 1000) {
            List<String> chunk = redis.opsForValue().multiGet(keys.subList(i, Math.min(keys.size(), i + 1000)));
            if (chunk != null) {
                values.addAll(chunk);
            }
        }
        return values.stream().filter(Objects::nonNull).map(this::read).toList();
    }

    // ---- groups ---------------------------------------------------------------------------------------------

    public Set<Integer> groupIds(String group) {
        Set<String> members = redis.opsForSet().members(RedisKeys.group(group));
        return members == null ? Set.of() : members.stream().map(Integer::valueOf).collect(Collectors.toSet());
    }

    public boolean groupExists(String group) {
        return Boolean.TRUE.equals(redis.hasKey(RedisKeys.group(group)));
    }

    /** Atomically replace a group's membership: write to a temp key, then RENAME. */
    public void replaceGroup(String group, Collection<Integer> ids) {
        String tmp = RedisKeys.tmp(RedisKeys.group(group));
        redis.delete(tmp);
        if (ids.isEmpty()) {
            redis.delete(RedisKeys.group(group));
            return;
        }
        redis.opsForSet().add(tmp, ids.stream().map(String::valueOf).toArray(String[]::new));
        redis.rename(tmp, RedisKeys.group(group));
    }

    public void saveGroupSummary(GroupSummary summary) {
        redis.opsForHash().put(RedisKeys.GROUPS, summary.id(), json.writeValueAsString(summary));
    }

    public Map<String, GroupSummary> groupSummaries() {
        return redis.<String, String>opsForHash().entries(RedisKeys.GROUPS).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey,
                        e -> json.readValue(e.getValue(), GroupSummary.class)));
    }

    // ---- name index -----------------------------------------------------------------------------------------

    /** Rebuild the search index from scratch and swap it in atomically. */
    public void rebuildNameIndex(Collection<Satellite> sats) {
        String tmp = RedisKeys.tmp(RedisKeys.NAME_INDEX);
        redis.delete(tmp);
        if (sats.isEmpty()) {
            return;
        }
        Set<ZSetOperations.TypedTuple<String>> tuples = sats.stream()
                .map(s -> ZSetOperations.TypedTuple.of(indexMember(s), 0d))
                .collect(Collectors.toSet());
        redis.opsForZSet().add(tmp, tuples);
        redis.rename(tmp, RedisKeys.NAME_INDEX);
    }

    /**
     * Search ids by name. Prefix matches come first (ZRANGEBYLEX), then substring matches (ZSCAN MATCH).
     * The index holds about 11k entries, so a full scan is a few milliseconds.
     */
    public List<Integer> searchIds(String query) {
        String q = query.toLowerCase().strip();
        LinkedHashSet<Integer> ids = new LinkedHashSet<>();
        Set<String> prefix = redis.opsForZSet().rangeByLex(RedisKeys.NAME_INDEX,
                Range.closed(q, q + "￿"), Limit.unlimited());
        if (prefix != null) {
            prefix.forEach(m -> ids.add(idOf(m)));
        }
        ScanOptions opts = ScanOptions.scanOptions().match("*" + escapeGlob(q) + "*").count(1000).build();
        try (Cursor<ZSetOperations.TypedTuple<String>> c = redis.opsForZSet().scan(RedisKeys.NAME_INDEX, opts)) {
            c.forEachRemaining(t -> ids.add(idOf(Objects.requireNonNull(t.getValue()))));
        }
        return new ArrayList<>(ids);
    }

    public long catalogVersion() {
        String v = redis.opsForValue().get(RedisKeys.CATALOG_VERSION);
        return v == null ? 0 : Long.parseLong(v);
    }

    public void bumpCatalogVersion() {
        redis.opsForValue().increment(RedisKeys.CATALOG_VERSION);
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private static String indexMember(Satellite s) {
        return s.name().toLowerCase() + "|" + s.noradId();
    }

    private static int idOf(String member) {
        return Integer.parseInt(member.substring(member.lastIndexOf('|') + 1));
    }

    private static String escapeGlob(String s) {
        return s.replaceAll("([*?\\[\\]\\\\^])", "\\\\$1");
    }

    private Satellite read(String v) {
        return json.readValue(v, Satellite.class);
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
