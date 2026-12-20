package com.satvision.locationservice.repository;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.store.KeyValueStore;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Live "moving" positions written by the tick, plus the cached orbit rings. */
@Repository
public class PositionRepository {

    private static final TypeReference<List<double[]>> POINTS = new TypeReference<>() {
    };
    private static final double GEO_MAX_LAT = 85.05112878;

    private final KeyValueStore store;
    private final JsonMapper json;

    public PositionRepository(KeyValueStore store, JsonMapper json) {
        this.store = store;
        this.json = json;
    }

    /** Replace the whole latest-positions hash and geo index atomically (temp key, then RENAME). */
    public void saveLatest(Collection<SatellitePosition> positions, Instant computedAt) {
        if (positions.isEmpty()) {
            return;
        }
        Map<String, String> map = new HashMap<>(positions.size() * 2);
        // Sub-satellite points for the GEO index. GEO only accepts latitudes within ±85.05°, so polar points
        // are clamped; the service re-checks the exact distance afterwards.
        Map<String, double[]> geo = new HashMap<>(positions.size() * 2);
        for (SatellitePosition p : positions) {
            String id = String.valueOf(p.id());
            map.put(id, json.writeValueAsString(p));
            geo.put(id, new double[] { p.lon(), Math.max(-GEO_MAX_LAT, Math.min(GEO_MAX_LAT, p.lat())) });
        }
        String tmp = RedisKeys.tmp(RedisKeys.POS_LATEST);
        store.delete(tmp);
        store.hPutAll(tmp, map);
        store.rename(tmp, RedisKeys.POS_LATEST);

        String geoTmp = RedisKeys.tmp(RedisKeys.POS_GEO);
        store.delete(geoTmp);
        store.geoAddAll(geoTmp, geo);
        store.rename(geoTmp, RedisKeys.POS_GEO);

        store.set(RedisKeys.POS_COMPUTED_AT, computedAt.toString());
    }

    /** Ids whose sub-satellite point is within {@code radiusKm} of (lat, lon), with their distance, nearest first. */
    public Map<Integer, Double> geoRadius(double lat, double lon, double radiusKm) {
        Map<Integer, Double> out = new LinkedHashMap<>();
        store.geoRadius(RedisKeys.POS_GEO, lat, lon, radiusKm).forEach((k, v) -> out.put(Integer.valueOf(k), v));
        return out;
    }

    public Optional<Instant> latestComputedAt() {
        return Optional.ofNullable(store.get(RedisKeys.POS_COMPUTED_AT)).map(Instant::parse);
    }

    public List<SatellitePosition> latest(Collection<Integer> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<String> values = store.hMultiGet(RedisKeys.POS_LATEST, ids.stream().map(String::valueOf).toList());
        List<SatellitePosition> out = new ArrayList<>(values.size());
        for (String v : values) {
            if (v != null) {
                out.add(json.readValue(v, SatellitePosition.class));
            }
        }
        return out;
    }

    public Optional<SatellitePosition> latest(int id) {
        return Optional.ofNullable(store.hGet(RedisKeys.POS_LATEST, String.valueOf(id)))
                .map(s -> json.readValue(s, SatellitePosition.class));
    }

    public List<SatellitePosition> allLatest() {
        return store.hGetAll(RedisKeys.POS_LATEST).values().stream()
                .filter(Objects::nonNull)
                .map(s -> json.readValue(s, SatellitePosition.class))
                .toList();
    }

    // ---- orbit ring cache ------------------------------------------------------------------------------------

    public Optional<List<double[]>> cachedOrbit(int id, long epochSec, int points) {
        return Optional.ofNullable(store.get(RedisKeys.orbit(id, epochSec, points)))
                .map(s -> json.readValue(s, POINTS));
    }

    public void cacheOrbit(int id, long epochSec, int points, List<double[]> eci, Duration ttl) {
        store.set(RedisKeys.orbit(id, epochSec, points), json.writeValueAsString(eci), ttl);
    }
}
