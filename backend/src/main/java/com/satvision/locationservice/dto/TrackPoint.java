package com.satvision.locationservice.dto;

import java.time.Instant;

import com.satvision.locationservice.domain.Zone;

/**
 * One time-stamped point of a satellite's path, ready for a timeline or scrubber UI.
 *
 * @param t         absolute time (UTC)
 * @param offsetSec seconds relative to the request's reference time (negative = past)
 * @param label     human-friendly relative label: "-30 min", "now", "+1 h 15 min"
 * @param phase     PAST, NOW or FUTURE, useful for styling (e.g. dim the past, dash the future)
 * @param zone      orbital altitude zone at this point
 */
public record TrackPoint(Instant t, long offsetSec, String label, Phase phase,
        double lat, double lon, double altKm, double speedKmS,
        double x, double y, double z, Zone zone) {

    public enum Phase {
        PAST, NOW, FUTURE
    }
}
