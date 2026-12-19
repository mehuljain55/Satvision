package com.satvision.locationservice.repository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import com.satvision.locationservice.dto.SatellitePosition;

import tools.jackson.databind.json.JsonMapper;

/** Followed satellites and their recorded trails ("where it actually went while you watched"). */
@Repository
public class TrackingRepository {

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public TrackingRepository(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public void follow(int id, Instant until) {
        redis.opsForZSet().add(RedisKeys.TRACK_ACTIVE, String.valueOf(id), until.toEpochMilli());
    }

    public void unfollow(int id) {
        redis.opsForZSet().remove(RedisKeys.TRACK_ACTIVE, String.valueOf(id));
    }

    public Optional<Instant> followingUntil(int id, Instant now) {
        Double score = redis.opsForZSet().score(RedisKeys.TRACK_ACTIVE, String.valueOf(id));
        if (score == null || score < now.toEpochMilli()) {
            return Optional.empty();
        }
        return Optional.of(Instant.ofEpochMilli(score.longValue()));
    }

    /** Drops expired follows, then returns the ids still followed. */
    public Set<Integer> activeIds(Instant now) {
        redis.opsForZSet().removeRangeByScore(RedisKeys.TRACK_ACTIVE, 0, now.toEpochMilli());
        Set<String> ids = redis.opsForZSet().range(RedisKeys.TRACK_ACTIVE, 0, -1);
        return ids == null ? Set.of() : ids.stream().map(Integer::valueOf).collect(java.util.stream.Collectors.toSet());
    }

    public void appendTrail(SatellitePosition p, int maxPoints, Duration ttl) {
        String key = RedisKeys.trail(p.id());
        redis.opsForList().rightPush(key, json.writeValueAsString(p));
        redis.opsForList().trim(key, -maxPoints, -1);
        redis.expire(key, ttl);
    }

    public List<SatellitePosition> trail(int id) {
        List<String> raw = redis.opsForList().range(RedisKeys.trail(id), 0, -1);
        return raw == null ? List.of() : raw.stream().map(s -> json.readValue(s, SatellitePosition.class)).toList();
    }

    public void clearTrail(int id) {
        redis.delete(RedisKeys.trail(id));
    }
}
