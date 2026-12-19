package com.satvision.locationservice.etl;

import java.time.Instant;
import java.util.List;

/** Result of one ETL run, stored in Redis ({@code sv:etl:last}) and returned by {@code GET /api/etl/status}. */
public record EtlReport(String runId, Instant startedAt, Instant finishedAt, String status,
        int totalSatellites, List<GroupResult> groups) {

    /**
     * @param source   "celestrak", "fallback" (bundled sample) or "kept" (fetch failed, previous data kept)
     * @param fetched  TLE sets read from the source
     * @param loaded   valid records written to Redis
     * @param rejected records dropped by validation (bad checksum, malformed lines)
     */
    public record GroupResult(String group, String source, int fetched, int loaded, int rejected, String message) {
    }
}
