package com.satvision.locationservice.store;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Range;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.domain.geo.GeoReference;

/** Redis implementation of {@link KeyValueStore} (StringRedisTemplate, Lettuce). */
public class RedisKeyValueStore implements KeyValueStore {

    private final StringRedisTemplate redis;

    public RedisKeyValueStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public String type() {
        return "redis";
    }

    @Override
    public boolean ping() {
        try {
            String pong = redis.execute((RedisCallback<String>) conn -> conn.ping());
            return "PONG".equalsIgnoreCase(pong);
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---- keys ----

    @Override
    public void delete(String key) {
        redis.delete(key);
    }

    @Override
    public void rename(String source, String target) {
        redis.rename(source, target);
    }

    @Override
    public boolean exists(String key) {
        return Boolean.TRUE.equals(redis.hasKey(key));
    }

    @Override
    public void expire(String key, Duration ttl) {
        redis.expire(key, ttl);
    }

    // ---- strings ----

    @Override
    public String get(String key) {
        return redis.opsForValue().get(key);
    }

    @Override
    public void set(String key, String value) {
        redis.opsForValue().set(key, value);
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        redis.opsForValue().set(key, value, ttl);
    }

    @Override
    public void setAll(Map<String, String> values, Duration ttl) {
        redis.executePipelined((RedisCallback<Object>) conn -> {
            values.forEach((k, v) -> conn.stringCommands().setEx(bytes(k), ttl.toSeconds(), bytes(v)));
            return null;
        });
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, value, ttl));
    }

    @Override
    public List<String> multiGet(List<String> keys) {
        List<String> out = new ArrayList<>(keys.size());
        for (int i = 0; i < keys.size(); i += 1000) {
            List<String> chunk = redis.opsForValue().multiGet(keys.subList(i, Math.min(keys.size(), i + 1000)));
            if (chunk != null) {
                out.addAll(chunk);
            }
        }
        return out;
    }

    @Override
    public long increment(String key) {
        Long v = redis.opsForValue().increment(key);
        return v == null ? 0 : v;
    }

    // ---- sets ----

    @Override
    public void sAdd(String key, Collection<String> members) {
        if (!members.isEmpty()) {
            redis.opsForSet().add(key, members.toArray(String[]::new));
        }
    }

    @Override
    public Set<String> sMembers(String key) {
        Set<String> m = redis.opsForSet().members(key);
        return m == null ? Set.of() : m;
    }

    // ---- hashes ----

    @Override
    public void hPut(String key, String field, String value) {
        redis.opsForHash().put(key, field, value);
    }

    @Override
    public void hPutAll(String key, Map<String, String> entries) {
        if (!entries.isEmpty()) {
            redis.opsForHash().putAll(key, entries);
        }
    }

    @Override
    public String hGet(String key, String field) {
        return redis.<String, String>opsForHash().get(key, field);
    }

    @Override
    public List<String> hMultiGet(String key, List<String> fields) {
        if (fields.isEmpty()) {
            return List.of();
        }
        List<String> v = redis.<String, String>opsForHash().multiGet(key, fields);
        return v == null ? List.of() : v;
    }

    @Override
    public Map<String, String> hGetAll(String key) {
        return redis.<String, String>opsForHash().entries(key);
    }

    // ---- sorted sets ----

    @Override
    public void zAdd(String key, String member, double score) {
        redis.opsForZSet().add(key, member, score);
    }

    @Override
    public void zAddAll(String key, Map<String, Double> memberScores) {
        if (memberScores.isEmpty()) {
            return;
        }
        Set<ZSetOperations.TypedTuple<String>> tuples = memberScores.entrySet().stream()
                .map(e -> ZSetOperations.TypedTuple.of(e.getKey(), e.getValue()))
                .collect(Collectors.toSet());
        redis.opsForZSet().add(key, tuples);
    }

    @Override
    public void zRem(String key, String member) {
        redis.opsForZSet().remove(key, member);
    }

    @Override
    public void zRemRangeByScore(String key, double min, double max) {
        redis.opsForZSet().removeRangeByScore(key, min, max);
    }

    @Override
    public Set<String> zRange(String key) {
        Set<String> s = redis.opsForZSet().range(key, 0, -1);
        return s == null ? Set.of() : s;
    }

    @Override
    public Double zScore(String key, String member) {
        return redis.opsForZSet().score(key, member);
    }

    @Override
    public List<String> zRangeByLexPrefix(String key, String prefix) {
        Set<String> s = redis.opsForZSet().rangeByLex(key, Range.closed(prefix, prefix + "￿"),
                Limit.unlimited());
        return s == null ? List.of() : new ArrayList<>(s);
    }

    @Override
    public List<String> zMembersContaining(String key, String substring) {
        List<String> out = new ArrayList<>();
        ScanOptions opts = ScanOptions.scanOptions().match("*" + escapeGlob(substring) + "*").count(1000).build();
        try (Cursor<ZSetOperations.TypedTuple<String>> c = redis.opsForZSet().scan(key, opts)) {
            c.forEachRemaining(t -> out.add(Objects.requireNonNull(t.getValue())));
        }
        return out;
    }

    // ---- lists ----

    @Override
    public void rPush(String key, String value) {
        redis.opsForList().rightPush(key, value);
    }

    @Override
    public void lKeepLast(String key, int keep) {
        redis.opsForList().trim(key, -keep, -1);
    }

    @Override
    public List<String> lRange(String key) {
        List<String> l = redis.opsForList().range(key, 0, -1);
        return l == null ? List.of() : l;
    }

    // ---- geo ----

    @Override
    public void geoAddAll(String key, Map<String, double[]> lonLat) {
        if (lonLat.isEmpty()) {
            return;
        }
        Map<String, Point> points = lonLat.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> new Point(e.getValue()[0], e.getValue()[1])));
        redis.opsForGeo().add(key, points);
    }

    @Override
    public LinkedHashMap<String, Double> geoRadius(String key, double lat, double lon, double radiusKm) {
        GeoResults<RedisGeoCommands.GeoLocation<String>> res = redis.opsForGeo().search(key,
                GeoReference.fromCoordinate(lon, lat), new Distance(radiusKm, Metrics.KILOMETERS),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().sortAscending());
        LinkedHashMap<String, Double> out = new LinkedHashMap<>();
        if (res != null) {
            res.getContent().forEach(r -> out.put(r.getContent().getName(), r.getDistance().getValue()));
        }
        return out;
    }

    private static String escapeGlob(String s) {
        return s.replaceAll("([*?\\[\\]\\\\^])", "\\\\$1");
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
