package com.satvision.locationservice.store;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.satvision.locationservice.config.SatVisionProperties;

/**
 * Chooses the storage backend from {@code satvision.store.type}:
 * <ul>
 * <li>{@code memory} (default): in-process, no external dependency;</li>
 * <li>{@code redis}: Redis. If Redis does not answer PING at startup and {@code satvision.store.fallback-to-memory}
 *     is true (the default), the service logs a warning and runs in memory instead of failing.</li>
 * </ul>
 */
@Configuration
public class StoreConfig {

    private static final Logger log = LoggerFactory.getLogger(StoreConfig.class);

    @Bean
    public KeyValueStore keyValueStore(SatVisionProperties props, ObjectProvider<StringRedisTemplate> redis) {
        SatVisionProperties.Store cfg = props.store();
        String type = cfg.type() == null ? "memory" : cfg.type().trim().toLowerCase();

        if ("memory".equals(type)) {
            log.info("Store: in-memory (satvision.store.type=memory)");
            return new InMemoryKeyValueStore();
        }
        if (!"redis".equals(type)) {
            throw new IllegalArgumentException("satvision.store.type must be 'memory' or 'redis', got '" + type + "'");
        }

        RedisKeyValueStore store = new RedisKeyValueStore(redis.getObject());
        if (store.ping()) {
            log.info("Store: Redis (connection OK)");
            return store;
        }
        if (cfg.fallbackToMemory()) {
            log.warn("Store: Redis is not reachable, so falling back to IN-MEMORY storage "
                    + "(data is not shared between instances and is lost on restart). "
                    + "Set satvision.store.fallback-to-memory=false to fail instead.");
            return new InMemoryKeyValueStore();
        }
        log.error("Store: Redis is not reachable and fallback-to-memory=false; requests will fail with 503 "
                + "until Redis is available");
        return store;
    }

    /** Drops expired in-memory keys every minute (Redis expires keys itself). */
    @Component
    static class InMemoryStoreMaintenance {

        private final KeyValueStore store;

        InMemoryStoreMaintenance(KeyValueStore store) {
            this.store = store;
        }

        @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
        void sweep() {
            if (store instanceof InMemoryKeyValueStore mem) {
                mem.sweep();
            }
        }
    }
}
