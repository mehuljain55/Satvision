package com.satvision.locationservice.service;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.satvision.locationservice.config.SatVisionProperties;
import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.repository.SatelliteRepository;

/**
 * Read-through, in-memory copy of the Redis catalogue, used by the position tick. Redis stays the source of truth.
 * The copy reloads when {@code sv:catalog:version} changes (i.e. after every ETL load).
 */
@Component
public class SatelliteCatalog {

    private static final Logger log = LoggerFactory.getLogger(SatelliteCatalog.class);

    private final SatelliteRepository repo;
    private final SatVisionProperties props;

    private volatile long version = -1;
    private volatile Map<Integer, Satellite> byId = Map.of();

    public SatelliteCatalog(SatelliteRepository repo, SatVisionProperties props) {
        this.repo = repo;
        this.props = props;
    }

    public synchronized void refreshIfChanged() {
        long v = repo.catalogVersion();
        if (v == version) {
            return;
        }
        Set<Integer> ids = new HashSet<>();
        props.source().groups().forEach(g -> ids.addAll(repo.groupIds(g.id())));
        List<Satellite> sats = repo.findAllById(ids);
        byId = sats.stream().collect(Collectors.toUnmodifiableMap(Satellite::noradId, Function.identity(),
                (a, b) -> a));
        version = v;
        log.info("Catalogue snapshot reloaded: version {}, {} satellites", v, byId.size());
    }

    public Collection<Satellite> all() {
        return byId.values();
    }

    public Satellite get(int id) {
        return byId.get(id);
    }
}
