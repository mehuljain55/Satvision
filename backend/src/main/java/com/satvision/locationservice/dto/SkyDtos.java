package com.satvision.locationservice.dto;

import java.time.Instant;
import java.util.List;

/** Payloads for "what is above me" (observer from the browser's GPS). */
public final class SkyDtos {

    private SkyDtos() {
    }

    /**
     * The observer as the server understood it. {@code x, y, z} is the pin position in scene coordinates.
     * The location is used only to compute this response and is never stored or logged.
     */
    public record Observer(double lat, double lon, double heightM, double x, double y, double z) {
    }

    /**
     * A satellite above the observer's horizon.
     *
     * @param azimuthDeg   0 = North, 90 = East (clockwise)
     * @param elevationDeg 0 = horizon, 90 = straight overhead
     * @param compass      16-point label of the azimuth, e.g. "NE"
     * @param rangeKm      straight-line distance from the observer
     */
    public record VisibleSatellite(int id, String name, String orbitClass, double azimuthDeg, double elevationDeg,
            String compass, double rangeKm, SatellitePosition position) {
    }

    public record SkyResponse(Instant computedAt, Observer observer, double minElevationDeg, int count,
            List<VisibleSatellite> satellites) {
    }

    /**
     * One pass of a satellite over the observer.
     *
     * @param quality "excellent" (max elevation ≥ 60°), "good" (≥ 30°) or "low"
     */
    public record Pass(Instant rise, double riseAzimuthDeg, String riseCompass,
            Instant peak, double peakElevationDeg, double peakAzimuthDeg, String peakCompass,
            Instant set, double setAzimuthDeg, String setCompass,
            long durationSec, String quality, boolean inProgress) {
    }

    public record PassesResponse(SatelliteSummary satellite, Observer observer, Instant from, Instant to,
            double minElevationDeg, int count, List<Pass> passes) {
    }
}
