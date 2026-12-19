package com.satvision.locationservice.repository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Repository;

import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.store.KeyValueStore;

import tools.jackson.databind.json.JsonMapper;

/** Followed satellites and their recorded trails ("where it actually went while you watched"). */
@Repository
public class TrackingRepository {

    private final KeyValueStore store;
    private final JsonMapper json;

    public TrackingRepository(KeyValueStore store, JsonMapper json) {
        this.store = store;
        this.json = json;
    }

    public void follow(int id, Instant until) {
        store.zAdd(RedisKeys.TRACK_ACTIVE, String.valueOf(id), until.toEpochMilli());
    }

    public void unfollow(int id) {
        store.zRem(RedisKeys.TRACK_ACTIVE, String.valueOf(id));
    }

    public Optional<Instant> followingUntil(int id, Instant now) {
        Double score = store.zScore(RedisKeys.TRACK_ACTIVE, String.valueOf(id));
        if (score == null || score < now.toEpochMilli()) {
            return Optional.empty();
        }
        return Optional.of(Instant.ofEpochMilli(score.longValue()));
    }

    /** Drops expired follows, then returns the ids still followed. */
    public Set<Integer> activeIds(Instant now) {
        store.zRemRangeByScore(RedisKeys.TRACK_ACTIVE, 0, now.toEpochMilli());
        return store.zRange(RedisKeys.TRACK_ACTIVE).stream().map(Integer::valueOf).collect(Collectors.toSet());
    }

    public void appendTrail(SatellitePosition p, int maxPoints, Duration ttl) {
        String key = RedisKeys.trail(p.id());
        store.rPush(key, json.writeValueAsString(p));
        store.lKeepLast(key, maxPoints);
        store.expire(key, ttl);
    }

    public List<SatellitePosition> trail(int id) {
        return store.lRange(RedisKeys.trail(id)).stream()
                .map(s -> json.readValue(s, SatellitePosition.class)).toList();
    }

    public void clearTrail(int id) {
        store.delete(RedisKeys.trail(id));
    }
}
