package com.satvision.locationservice.store;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The small set of Redis-style operations the service needs. There are two implementations:
 * <ul>
 * <li>{@link InMemoryKeyValueStore}: in-process, the default ({@code satvision.store.type=memory});</li>
 * <li>{@link RedisKeyValueStore}: Redis ({@code satvision.store.type=redis}), falling back to memory if Redis
 *     cannot be reached at startup.</li>
 * </ul>
 * The repositories only talk to this interface, so the backend behaves the same either way.
 */
public interface KeyValueStore {

    /** "memory" or "redis": the backend actually in use. */
    String type();

    /** Liveness check for health reporting: true when the backend answers. */
    boolean ping();

    // ---- keys ----
    void delete(String key);

    /** Atomically replace {@code target} with {@code source} (like Redis RENAME). */
    void rename(String source, String target);

    boolean exists(String key);

    void expire(String key, Duration ttl);

    // ---- strings ----
    String get(String key);

    void set(String key, String value);

    void set(String key, String value, Duration ttl);

    /** Bulk write with one TTL (pipelined in Redis). */
    void setAll(Map<String, String> values, Duration ttl);

    /** SET NX with expiry: true if the key was set. */
    boolean setIfAbsent(String key, String value, Duration ttl);

    /** Values in key order; missing keys give null entries. */
    List<String> multiGet(List<String> keys);

    long increment(String key);

    // ---- sets ----
    void sAdd(String key, Collection<String> members);

    Set<String> sMembers(String key);

    // ---- hashes ----
    void hPut(String key, String field, String value);

    void hPutAll(String key, Map<String, String> entries);

    String hGet(String key, String field);

    /** Values in field order; missing fields give null entries. */
    List<String> hMultiGet(String key, List<String> fields);

    Map<String, String> hGetAll(String key);

    // ---- sorted sets ----
    void zAdd(String key, String member, double score);

    void zAddAll(String key, Map<String, Double> memberScores);

    void zRem(String key, String member);

    void zRemRangeByScore(String key, double min, double max);

    /** All members, lowest score first. */
    Set<String> zRange(String key);

    Double zScore(String key, String member);

    /** Members (all scored 0) starting with {@code prefix}, in lexicographic order. */
    List<String> zRangeByLexPrefix(String key, String prefix);

    /** Members containing {@code substring} (literal, not a pattern). */
    List<String> zMembersContaining(String key, String substring);

    // ---- lists ----
    void rPush(String key, String value);

    /** Keep only the last {@code keep} elements. */
    void lKeepLast(String key, int keep);

    List<String> lRange(String key);

    // ---- geo ----
    /** member → {lon, lat} (degrees). Latitude must be within ±85.05112878. */
    void geoAddAll(String key, Map<String, double[]> lonLat);

    /** Members within {@code radiusKm} of (lat, lon) → distance in km, nearest first. */
    LinkedHashMap<String, Double> geoRadius(String key, double lat, double lon, double radiusKm);
}
