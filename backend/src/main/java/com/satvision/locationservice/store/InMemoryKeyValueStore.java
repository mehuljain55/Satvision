package com.satvision.locationservice.store;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;

/**
 * In-process implementation of {@link KeyValueStore}. It follows the Redis behaviour the service relies on: TTLs,
 * RENAME, lexicographic order, capped lists and geo radius search (haversine on a 6371 km sphere, as Redis does).
 *
 * Data lives only in this JVM. It is lost on restart (the startup ETL reloads it) and is not shared between instances.
 */
public class InMemoryKeyValueStore implements KeyValueStore {

    private static final double EARTH_RADIUS_KM = 6372.797560856; // radius Redis GEO uses

    /** One stored value plus its expiry (epoch millis, 0 = never). */
    private static final class Entry {
        final Object value;
        volatile long expiresAt;

        Entry(Object value, long expiresAt) {
            this.value = value;
            this.expiresAt = expiresAt;
        }

        boolean expired(long now) {
            return expiresAt != 0 && expiresAt <= now;
        }
    }

    private final ConcurrentHashMap<String, Entry> data = new ConcurrentHashMap<>();

    @Override
    public String type() {
        return "memory";
    }

    @Override
    public boolean ping() {
        return true;
    }

    // ---- internals ----

    private static long deadline(Duration ttl) {
        return ttl == null ? 0 : System.currentTimeMillis() + ttl.toMillis();
    }

    private Object live(String key) {
        Entry e = data.get(key);
        if (e == null) {
            return null;
        }
        if (e.expired(System.currentTimeMillis())) {
            data.remove(key, e);
            return null;
        }
        return e.value;
    }

    @SuppressWarnings("unchecked")
    private <T> T container(String key, Class<T> type, java.util.function.Supplier<T> create) {
        while (true) {
            Object v = live(key);
            if (v != null) {
                if (!type.isInstance(v)) {
                    throw new IllegalStateException("WRONGTYPE key " + key);
                }
                return (T) v;
            }
            T fresh = create.get();
            if (data.putIfAbsent(key, new Entry(fresh, 0)) == null) {
                return fresh;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T existing(String key, Class<T> type) {
        Object v = live(key);
        return type.isInstance(v) ? (T) v : null;
    }

    /** Drop expired keys. Called periodically by {@link StoreConfig}, and cheap. */
    public void sweep() {
        long now = System.currentTimeMillis();
        data.entrySet().removeIf(e -> e.getValue().expired(now));
    }

    public int size() {
        return data.size();
    }

    // ---- keys ----

    @Override
    public void delete(String key) {
        data.remove(key);
    }

    @Override
    public void rename(String source, String target) {
        Entry e = data.remove(source);
        if (e == null) {
            throw new IllegalStateException("ERR no such key " + source);
        }
        data.put(target, e);
    }

    @Override
    public boolean exists(String key) {
        return live(key) != null;
    }

    @Override
    public void expire(String key, Duration ttl) {
        Entry e = data.get(key);
        if (e != null) {
            e.expiresAt = deadline(ttl);
        }
    }

    // ---- strings ----

    @Override
    public String get(String key) {
        return existing(key, String.class);
    }

    @Override
    public void set(String key, String value) {
        data.put(key, new Entry(value, 0));
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        data.put(key, new Entry(value, deadline(ttl)));
    }

    @Override
    public void setAll(Map<String, String> values, Duration ttl) {
        long d = deadline(ttl);
        values.forEach((k, v) -> data.put(k, new Entry(v, d)));
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        live(key); // clears an expired entry first
        return data.putIfAbsent(key, new Entry(value, deadline(ttl))) == null;
    }

    @Override
    public List<String> multiGet(List<String> keys) {
        List<String> out = new ArrayList<>(keys.size());
        keys.forEach(k -> out.add(get(k)));
        return out;
    }

    @Override
    public synchronized long increment(String key) {
        String v = get(key);
        long n = (v == null ? 0 : Long.parseLong(v)) + 1;
        Entry old = data.get(key);
        data.put(key, new Entry(String.valueOf(n), old == null ? 0 : old.expiresAt));
        return n;
    }

    // ---- sets ----

    @Override
    public void sAdd(String key, Collection<String> members) {
        container(key, SetValue.class, SetValue::new).set.addAll(members);
    }

    @Override
    public Set<String> sMembers(String key) {
        SetValue s = existing(key, SetValue.class);
        return s == null ? Set.of() : Set.copyOf(s.set);
    }

    private static final class SetValue {
        final Set<String> set = ConcurrentHashMap.newKeySet();
    }

    // ---- hashes ----

    @Override
    public void hPut(String key, String field, String value) {
        container(key, HashValue.class, HashValue::new).map.put(field, value);
    }

    @Override
    public void hPutAll(String key, Map<String, String> entries) {
        container(key, HashValue.class, HashValue::new).map.putAll(entries);
    }

    @Override
    public String hGet(String key, String field) {
        HashValue h = existing(key, HashValue.class);
        return h == null ? null : h.map.get(field);
    }

    @Override
    public List<String> hMultiGet(String key, List<String> fields) {
        HashValue h = existing(key, HashValue.class);
        List<String> out = new ArrayList<>(fields.size());
        fields.forEach(f -> out.add(h == null ? null : h.map.get(f)));
        return out;
    }

    @Override
    public Map<String, String> hGetAll(String key) {
        HashValue h = existing(key, HashValue.class);
        return h == null ? Map.of() : Map.copyOf(h.map);
    }

    private static final class HashValue {
        final Map<String, String> map = new ConcurrentHashMap<>();
    }

    // ---- sorted sets ----

    private static final class ZSetValue {
        /** member → score; the skip-list order gives the lexicographic order for score-0 members. */
        final ConcurrentSkipListMap<String, Double> members = new ConcurrentSkipListMap<>();
    }

    @Override
    public void zAdd(String key, String member, double score) {
        container(key, ZSetValue.class, ZSetValue::new).members.put(member, score);
    }

    @Override
    public void zAddAll(String key, Map<String, Double> memberScores) {
        container(key, ZSetValue.class, ZSetValue::new).members.putAll(memberScores);
    }

    @Override
    public void zRem(String key, String member) {
        ZSetValue z = existing(key, ZSetValue.class);
        if (z != null) {
            z.members.remove(member);
        }
    }

    @Override
    public void zRemRangeByScore(String key, double min, double max) {
        ZSetValue z = existing(key, ZSetValue.class);
        if (z != null) {
            z.members.entrySet().removeIf(e -> e.getValue() >= min && e.getValue() <= max);
        }
    }

    @Override
    public Set<String> zRange(String key) {
        ZSetValue z = existing(key, ZSetValue.class);
        if (z == null) {
            return Set.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        z.members.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .forEach(e -> out.add(e.getKey()));
        return out;
    }

    @Override
    public Double zScore(String key, String member) {
        ZSetValue z = existing(key, ZSetValue.class);
        return z == null ? null : z.members.get(member);
    }

    @Override
    public List<String> zRangeByLexPrefix(String key, String prefix) {
        ZSetValue z = existing(key, ZSetValue.class);
        if (z == null) {
            return List.of();
        }
        return new ArrayList<>(z.members.subMap(prefix, true, prefix + Character.MAX_VALUE, true).keySet());
    }

    @Override
    public List<String> zMembersContaining(String key, String substring) {
        ZSetValue z = existing(key, ZSetValue.class);
        if (z == null) {
            return List.of();
        }
        return z.members.keySet().stream().filter(m -> m.contains(substring)).toList();
    }

    // ---- lists ----

    private static final class ListValue {
        final List<String> list = new ArrayList<>();
    }

    @Override
    public void rPush(String key, String value) {
        ListValue l = container(key, ListValue.class, ListValue::new);
        synchronized (l) {
            l.list.add(value);
        }
    }

    @Override
    public void lKeepLast(String key, int keep) {
        ListValue l = existing(key, ListValue.class);
        if (l == null) {
            return;
        }
        synchronized (l) {
            int extra = l.list.size() - keep;
            if (extra > 0) {
                l.list.subList(0, extra).clear();
            }
        }
    }

    @Override
    public List<String> lRange(String key) {
        ListValue l = existing(key, ListValue.class);
        if (l == null) {
            return List.of();
        }
        synchronized (l) {
            return List.copyOf(l.list);
        }
    }

    // ---- geo ----

    private static final class GeoValue {
        final Map<String, double[]> points = new ConcurrentHashMap<>();
    }

    @Override
    public void geoAddAll(String key, Map<String, double[]> lonLat) {
        container(key, GeoValue.class, GeoValue::new).points.putAll(lonLat);
    }

    @Override
    public LinkedHashMap<String, Double> geoRadius(String key, double lat, double lon, double radiusKm) {
        GeoValue g = existing(key, GeoValue.class);
        LinkedHashMap<String, Double> out = new LinkedHashMap<>();
        if (g == null) {
            return out;
        }
        List<Map.Entry<String, Double>> hits = new ArrayList<>();
        g.points.forEach((member, ll) -> {
            double d = haversineKm(lat, lon, ll[1], ll[0]);
            if (d <= radiusKm) {
                hits.add(Map.entry(member, d));
            }
        });
        hits.sort(Comparator.comparingDouble(Map.Entry::getValue));
        hits.forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dp = p2 - p1;
        double dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}
