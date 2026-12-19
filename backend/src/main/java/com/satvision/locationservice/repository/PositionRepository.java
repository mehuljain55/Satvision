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

import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Repository;

import com.satvision.locationservice.dto.SatellitePosition;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Live "moving" positions written by the tick, plus the cached orbit rings. */
@Repository
public class PositionRepository {

    private static final TypeReference<List<double[]>> POINTS = new TypeReference<>() {
    };

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public PositionRepository(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    /** Replace the whole latest-positions hash atomically (temp hash, then RENAME). */
    public void saveLatest(Collection<SatellitePosition> positions, Instant computedAt) {
        if (positions.isEmpty()) {
            return;
        }
        Map<String, String> map = new HashMap<>(positions.size() * 2);
        for (SatellitePosition p : positions) {
            map.put(String.valueOf(p.id()), json.writeValueAsString(p));
        }
        String tmp = RedisKeys.tmp(RedisKeys.POS_LATEST);
        redis.delete(tmp);
        redis.opsForHash().putAll(tmp, map);
        redis.rename(tmp, RedisKeys.POS_LATEST);

        // Sub-satellite points in a Redis GEO set. Redis GEO only accepts latitudes within ±85.05113°,
        // so polar points are clamped; the service re-checks the exact distance afterwards.
        Map<String, Point> geo = new HashMap<>(positions.size() * 2);
        for (SatellitePosition p : positions) {
            double lat = Math.max(-85.05112878, Math.min(85.05112878, p.lat()));
            geo.put(String.valueOf(p.id()), new Point(p.lon(), lat));
        }
        String geoTmp = RedisKeys.tmp(RedisKeys.POS_GEO);
        redis.delete(geoTmp);
        redis.opsForGeo().add(geoTmp, geo);
        redis.rename(geoTmp, RedisKeys.POS_GEO);

        redis.opsForValue().set(RedisKeys.POS_COMPUTED_AT, computedAt.toString());
    }

    /** Ids whose sub-satellite point is within {@code radiusKm} of (lat, lon), with their distance, nearest first. */
    public Map<Integer, Double> geoRadius(double lat, double lon, double radiusKm) {
        GeoResults<RedisGeoCommands.GeoLocation<String>> res = redis.opsForGeo().search(RedisKeys.POS_GEO,
                GeoReference.fromCoordinate(lon, lat), new Distance(radiusKm, Metrics.KILOMETERS),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().sortAscending());
        Map<Integer, Double> out = new LinkedHashMap<>();
        if (res != null) {
            res.getContent().forEach(r -> out.put(Integer.valueOf(r.getContent().getName()),
                    r.getDistance().getValue()));
        }
        return out;
    }

    public Optional<Instant> latestComputedAt() {
        return Optional.ofNullable(redis.opsForValue().get(RedisKeys.POS_COMPUTED_AT)).map(Instant::parse);
    }

    public List<SatellitePosition> latest(Collection<Integer> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Object> fields = ids.stream().map(String::valueOf).map(Object.class::cast).toList();
        List<Object> values = redis.opsForHash().multiGet(RedisKeys.POS_LATEST, fields);
        List<SatellitePosition> out = new ArrayList<>(values.size());
        for (Object v : values) {
            if (v != null) {
                out.add(json.readValue((String) v, SatellitePosition.class));
            }
        }
        return out;
    }

    public Optional<SatellitePosition> latest(int id) {
        Object v = redis.opsForHash().get(RedisKeys.POS_LATEST, String.valueOf(id));
        return Optional.ofNullable(v).map(s -> json.readValue((String) s, SatellitePosition.class));
    }

    public List<SatellitePosition> allLatest() {
        return redis.<String, String>opsForHash().values(RedisKeys.POS_LATEST).stream()
                .filter(Objects::nonNull)
                .map(s -> json.readValue(s, SatellitePosition.class))
                .toList();
    }

    // ---- orbit ring cache ------------------------------------------------------------------------------------

    public Optional<List<double[]>> cachedOrbit(int id, long epochSec, int points) {
        String v = redis.opsForValue().get(RedisKeys.orbit(id, epochSec, points));
        return Optional.ofNullable(v).map(s -> json.readValue(s, POINTS));
    }

    public void cacheOrbit(int id, long epochSec, int points, List<double[]> eci, Duration ttl) {
        redis.opsForValue().set(RedisKeys.orbit(id, epochSec, points), json.writeValueAsString(eci), ttl);
    }
}
