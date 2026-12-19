package com.satvision.locationservice.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * All tunables live under the {@code satvision.*} prefix (see application.yml).
 */
@ConfigurationProperties(prefix = "satvision")
public record SatVisionProperties(
        Store store,
        Source source,
        Etl etl,
        Positions positions,
        Tracking tracking,
        Cors cors) {

    /**
     * Storage backend.
     *
     * @param type             "memory" (default) or "redis"
     * @param fallbackToMemory with type=redis: use memory if Redis is unreachable at startup (default true)
     */
    public record Store(String type, boolean fallbackToMemory) {
    }

    /** Open data source: CelesTrak GP (TLE) API. No API key needed. */
    public record Source(String baseUrl, String userAgent, Duration timeout, List<GroupDef> groups) {
    }

    /** One CelesTrak group to ingest: CelesTrak group id, display label and a suggested UI colour. */
    public record GroupDef(String id, String label, String color) {
    }

    public record Etl(boolean runOnStartup, String cron, boolean useFallbackWhenEmpty, Duration entityTtl) {
    }

    public record Positions(boolean enabled, long tickMs) {
    }

    public record Tracking(Duration followTtl, int trailMaxPoints, int maxTrackMinutes, int maxTrackPoints) {
    }

    public record Cors(List<String> allowedOrigins) {
    }
}
