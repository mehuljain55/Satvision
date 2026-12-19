package com.satvision.locationservice.dto;

import java.time.Instant;
import java.util.List;

import com.satvision.locationservice.domain.Zone;

/** Small response envelopes, grouped in one place. */
public final class Responses {

    private Responses() {
    }

    public record CatalogResponse(String group, int count, Instant generatedAt, List<CatalogItem> items) {
    }

    public record PageResponse<T>(List<T> items, long total, int page, int size) {
    }

    /**
     * @param source "celestrak" when the last ETL fetched live data, "fallback" when the bundled sample was used
     */
    public record GroupSummary(String id, String label, String color, long count, Instant updatedAt, String source) {
    }

    /**
     * @param computedAt when the server tick computed these positions; null if no tick has run yet
     */
    public record PositionSnapshot(Instant computedAt, int count, List<SatellitePosition> positions) {
    }

    /**
     * Data for a click on a satellite: its time-stamped path around "now", plus the trail recorded live in Redis.
     *
     * @param referenceTime   the "now" the offsets are relative to (the {@code at} parameter, or the server time)
     * @param nowIndex        index into {@code points} of the point closest to {@code referenceTime}
     * @param mapSegments     [startIndex, endIndex] ranges (inclusive) that do not cross the ±180° meridian,
     *                        for drawing the ground track on a 2D map without horizontal lines across it
     * @param recordedTrail   positions the server tick has actually recorded while this satellite was followed
     * @param followingUntil  when the server stops recording the trail unless the follow is renewed (null = not followed)
     */
    public record TrackResponse(SatelliteSummary satellite, Instant referenceTime, int stepSeconds, int nowIndex,
            List<TrackPoint> points, List<int[]> mapSegments, List<ZoneTransition> zoneTransitions,
            List<SatellitePosition> recordedTrail, Instant followingUntil, double tleAgeDays, String accuracyHint) {
    }

    /** The satellite crosses from one altitude zone to another between two track points (common for HEO orbits). */
    public record ZoneTransition(Instant t, String label, Zone from, Zone to, int pointIndex) {
    }

    /**
     * A 3D zone shell for rendering and a live count of satellites inside it.
     *
     * @param innerRadius inner sphere radius in scene units (Earth = 1)
     * @param outerRadius outer sphere radius in scene units
     * @param orbital     true = the satellite altitude zones (exclusive); false = an overlay (radiation belt)
     * @param liveCount   satellites in this zone at the latest tick (null for overlays when not computed)
     */
    public record ZoneInfo(Zone id, String label, double innerKm, double outerKm, double innerRadius,
            double outerRadius, boolean orbital, String color, String description, Long liveCount) {
    }

    public record ZonesResponse(Instant computedAt, List<ZoneInfo> zones) {
    }

    /** A satellite found by a 3D region query, with its ground distance from the query centre. */
    public record RegionHit(SatellitePosition position, String name, double groundDistanceKm) {
    }

    /**
     * Result of a 3D cylinder query: everything within {@code radiusKm} (ground distance) of (lat, lon)
     * with altitude between {@code minAltKm} and {@code maxAltKm}.
     */
    public record RegionResponse(Instant computedAt, double lat, double lon, double radiusKm, double minAltKm,
            double maxAltKm, int count, List<RegionHit> hits) {
    }

    /**
     * A full revolution, for drawing the orbit ring in 3D.
     *
     * @param scene             points [x, y, z] in scene coordinates (Earth-fixed as of {@code at})
     * @param eciKm             the same points in the inertial frame, km [x, y, z] (z = north)
     * @param gmstRad           Earth rotation angle at {@code at}; scene ring = eci rotated by -gmstRad around the pole
     * @param earthRotationRadPerSec to keep the ring right as time passes without refetching:
     *                          rotate the ring around scene +Y by -(earthRotationRadPerSec * elapsedSeconds)
     */
    public record OrbitResponse(int id, Instant at, double periodMinutes, int pointCount, List<double[]> scene,
            List<double[]> eciKm, double gmstRad, double earthRotationRadPerSec) {
    }

    public record FollowResponse(int id, boolean following, Instant followingUntil, int trailPoints) {
    }

    public record ApiError(int status, String error, String message, String path, Instant timestamp) {
    }
}
