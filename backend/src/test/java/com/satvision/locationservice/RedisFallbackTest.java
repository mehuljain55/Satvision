package com.satvision.locationservice;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.satvision.locationservice.store.KeyValueStore;
import com.satvision.locationservice.store.StoreHealthIndicator;

/** store.type=redis with Redis unreachable: the service must start and run in memory. */
@SpringBootTest(properties = {
        "satvision.store.type=redis",
        "satvision.store.fallback-to-memory=true",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1",
        "spring.data.redis.connect-timeout=1s",
        "satvision.etl.run-on-startup=false",
        "satvision.positions.enabled=false",
        "satvision.etl.cron=-" })
class RedisFallbackTest {

    @Autowired KeyValueStore store;
    @Autowired StoreHealthIndicator health;

    @Test
    void fallsBackToMemoryWhenRedisIsDown() {
        assertThat(store.type()).isEqualTo("memory");
        var h = health.health();
        assertThat(h.getStatus().getCode()).isEqualTo("UP");
        assertThat(h.getDetails()).containsEntry("type", "memory").containsEntry("configured", "redis")
                .containsKey("note");
    }
}
