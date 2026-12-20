package com.satvision.locationservice.orbit;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import com.github.amsacode.predict4java.SatPos;
import com.github.amsacode.predict4java.SatelliteFactory;
import com.github.amsacode.predict4java.TLE;
import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.domain.Zone;
import com.satvision.locationservice.dto.SatellitePosition;

/**
 * SGP4/SDP4 propagation (predict4java) plus frame conversions.
 * Propagator instances are cached per satellite and TLE epoch so the position tick stays cheap.
 */
@Component
public class OrbitPropagator {

    private record Cached(Instant epoch, com.github.amsacode.predict4java.Satellite sgp4) {
    }

    private final Map<Integer, Cached> cache = new ConcurrentHashMap<>();

    /** Geodetic state: latitude and longitude in degrees, altitude in km, ECI position in km. */
    public record State(Instant t, double latDeg, double lonDeg, double altKm, double[] eciKm) {
    }

    private com.github.amsacode.predict4java.Satellite sgp4(Satellite sat) {
        Cached c = cache.get(sat.noradId());
        if (c == null || !c.epoch().equals(sat.tleEpoch())) {
            TLE tle = new TLE(new String[] { sat.name(), sat.tleLine1(), sat.tleLine2() });
            c = new Cached(sat.tleEpoch(), SatelliteFactory.createSatellite(tle));
            cache.put(sat.noradId(), c);
        }
        return c.sgp4();
    }

    public void evict(int noradId) {
        cache.remove(noradId);
    }

    public State state(Satellite sat, Instant t) {
        var engine = sgp4(sat);
        SatPos p;
        synchronized (engine) {
            engine.calculateSatelliteVectors(Date.from(t));
            p = engine.calculateSatelliteGroundTrack();
        }
        double latDeg = Math.toDegrees(p.getLatitude());
        double lonDeg = GeoMath.normalizeLonDeg(Math.toDegrees(p.getLongitude()));
        double altKm = p.getAltitude();
        double[] ecef = GeoMath.geodeticToEcef(Math.toRadians(latDeg), Math.toRadians(lonDeg), altKm);
        double[] eci = GeoMath.ecefToEci(ecef, GeoMath.gmst(t));
        return new State(t, latDeg, lonDeg, altKm, eci);
    }

    /** Position at {@code t}; speed is the inertial speed from a one-second central difference. */
    public SatellitePosition position(Satellite sat, Instant t) {
        State now = state(sat, t);
        State before = state(sat, t.minusMillis(500));
        State after = state(sat, t.plusMillis(500));
        double dx = after.eciKm()[0] - before.eciKm()[0];
        double dy = after.eciKm()[1] - before.eciKm()[1];
        double dz = after.eciKm()[2] - before.eciKm()[2];
        double speed = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return toPosition(sat.noradId(), now, speed);
    }

    /**
     * Positions for a range of instants. Each point gets its own ±0.5 s speed, because a chord between coarse
     * samples (for example 5 min apart) would under-report the speed.
     */
    public List<SatellitePosition> path(Satellite sat, Instant from, Instant to, Duration step) {
        List<SatellitePosition> out = new ArrayList<>();
        for (Instant t = from; !t.isAfter(to); t = t.plus(step)) {
            out.add(position(sat, t));
        }
        return out;
    }

    /** One full revolution starting at {@code at}, sampled into {@code points} points, in the ECI frame (km). */
    public List<double[]> orbitEci(Satellite sat, Instant at, int points) {
        long periodMs = Math.round(sat.periodMinutes() * 60_000);
        List<double[]> out = new ArrayList<>(points + 1);
        for (int i = 0; i <= points; i++) {
            Instant t = at.plusMillis(periodMs * i / points);
            out.add(state(sat, t).eciKm());
        }
        return out;
    }

    private static SatellitePosition toPosition(int id, State s, double speedKmS) {
        double[] scene = GeoMath.toScene(s.latDeg(), s.lonDeg(), s.altKm());
        return new SatellitePosition(id, s.t(),
                GeoMath.round(s.latDeg(), 5), GeoMath.round(s.lonDeg(), 5), GeoMath.round(s.altKm(), 3),
                GeoMath.round(speedKmS, 4),
                GeoMath.round(scene[0], 6), GeoMath.round(scene[1], 6), GeoMath.round(scene[2], 6),
                Zone.ofAltitude(s.altKm()));
    }
}
