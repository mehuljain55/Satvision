package com.satvision.locationservice.store;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

import com.satvision.locationservice.config.SatVisionProperties;

/**
 * Health entry "store": which backend is active and whether it answers. This replaces Spring's built-in Redis
 * health check, which would report DOWN in memory mode.
 */
@Component("store")
public class StoreHealthIndicator implements HealthIndicator {

    private final KeyValueStore store;
    private final SatVisionProperties props;

    public StoreHealthIndicator(KeyValueStore store, SatVisionProperties props) {
        this.store = store;
        this.props = props;
    }

    @Override
    public Health health() {
        boolean fellBack = "redis".equalsIgnoreCase(props.store().type()) && "memory".equals(store.type());
        Health.Builder b = store.ping() ? Health.up() : Health.down();
        b.withDetail("type", store.type())
                .withDetail("configured", props.store().type());
        if (fellBack) {
            b.withDetail("note", "Redis was unreachable at startup, so the service is running in memory");
        }
        return b.build();
    }
}
