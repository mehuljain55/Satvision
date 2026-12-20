package com.satvision.locationservice.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.dto.Responses.PositionSnapshot;
import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.dto.SatelliteSummary;
import com.satvision.locationservice.dto.SkyDtos.Observer;
import com.satvision.locationservice.dto.SkyDtos.Pass;
import com.satvision.locationservice.dto.SkyDtos.PassesResponse;
import com.satvision.locationservice.dto.SkyDtos.SkyResponse;
import com.satvision.locationservice.dto.SkyDtos.VisibleSatellite;
import com.satvision.locationservice.orbit.GeoMath;
import com.satvision.locationservice.orbit.ObserverMath;
import com.satvision.locationservice.orbit.OrbitPropagator;
import com.satvision.locationservice.repository.SatelliteRepository;

/**
 * "Satellites above me": the frontend sends the user's GPS position and the server computes look angles.
 * The observer location is only used for the calculation: it is never written to Redis or the logs.
 */
@Service
public class SkyService {

    private static final Duration COARSE_STEP = Duration.ofSeconds(20);

    private final SatelliteService satelliteService;
    private final SatelliteRepository repo;
    private final OrbitPropagator propagator;

    public SkyService(SatelliteService satelliteService, SatelliteRepository repo, OrbitPropagator propagator) {
        this.satelliteService = satelliteService;
        this.repo = repo;
        this.propagator = propagator;
    }

    public static Observer observer(double lat, double lon, double heightM) {
        double[] scene = GeoMath.toScene(lat, lon, heightM / 1000.0);
        return new Observer(lat, lon, heightM, GeoMath.round(scene[0], 6), GeoMath.round(scene[1], 6),
                GeoMath.round(scene[2], 6));
    }

    /** Everything above {@code minElevationDeg} for the observer, highest first. */
    public SkyResponse overhead(double lat, double lon, double heightM, double minElevationDeg, String group,
            Instant at, int limit) {
        PositionSnapshot snap = satelliteService.positions(group, null, at);
        double hKm = heightM / 1000.0;
        List<Object[]> visible = new ArrayList<>();
        for (SatellitePosition p : snap.positions()) {
            double[] look = ObserverMath.lookAngles(lat, lon, hKm, p.lat(), p.lon(), p.altKm());
            if (look[1] >= minElevationDeg) {
                visible.add(new Object[] { p, look });
            }
        }
        visible.sort(Comparator.comparingDouble(o -> -((double[]) o[1])[1]));
        List<Object[]> top = visible.subList(0, Math.min(limit, visible.size()));

        Map<Integer, Satellite> sats = new HashMap<>();
        repo.findAllById(top.stream().map(o -> ((SatellitePosition) o[0]).id()).toList())
                .forEach(s -> sats.put(s.noradId(), s));

        List<VisibleSatellite> out = new ArrayList<>(top.size());
        for (Object[] o : top) {
            SatellitePosition p = (SatellitePosition) o[0];
            double[] look = (double[]) o[1];
            Satellite s = sats.get(p.id());
            out.add(new VisibleSatellite(p.id(), s == null ? null : s.name(),
                    s == null ? null : s.orbitClass().name(),
                    GeoMath.round(look[0], 2), GeoMath.round(look[1], 2), ObserverMath.compass(look[0]),
                    GeoMath.round(look[2], 1), p));
        }
        return new SkyResponse(snap.computedAt(), observer(lat, lon, heightM), minElevationDeg, out.size(), out);
    }

    /**
     * Upcoming passes of one satellite over the observer: a coarse 20 s scan, then horizon crossings refined
     * by bisection to about 1 s.
     */
    public PassesResponse passes(int id, double lat, double lon, double heightM, double minElevationDeg,
            Instant from, int hours) {
        Satellite s = satelliteService.get(id);
        Instant start = (from == null ? Instant.now() : from).truncatedTo(ChronoUnit.SECONDS);
        Instant end = start.plus(Duration.ofHours(hours));
        double hKm = heightM / 1000.0;

        List<Pass> passes = new ArrayList<>();
        Instant t = start;
        double prevEl = elevation(s, t, lat, lon, hKm);
        Instant rise = prevEl >= minElevationDeg ? start : null;
        boolean startedInProgress = rise != null;
        while (t.isBefore(end)) {
            Instant next = t.plus(COARSE_STEP);
            double el = elevation(s, next, lat, lon, hKm);
            if (rise == null && prevEl < minElevationDeg && el >= minElevationDeg) {
                rise = crossing(s, t, next, lat, lon, hKm, minElevationDeg);
            } else if (rise != null && prevEl >= minElevationDeg && el < minElevationDeg) {
                Instant set = crossing(s, t, next, lat, lon, hKm, minElevationDeg);
                passes.add(buildPass(s, rise, set, lat, lon, hKm, startedInProgress && passes.isEmpty()));
                rise = null;
            }
            prevEl = el;
            t = next;
        }
        if (rise != null) { // still above the horizon when the window ends
            passes.add(buildPass(s, rise, end, lat, lon, hKm, startedInProgress && passes.isEmpty()));
        }
        return new PassesResponse(SatelliteSummary.of(s), observer(lat, lon, heightM), start, end, minElevationDeg,
                passes.size(), passes);
    }

    private Pass buildPass(Satellite s, Instant rise, Instant set, double lat, double lon, double hKm,
            boolean inProgress) {
        Instant peak = rise;
        double peakEl = -90;
        long span = Math.max(1, Duration.between(rise, set).getSeconds());
        long step = Math.max(1, span / 60);
        for (long k = 0; k <= span; k += step) {
            Instant ti = rise.plusSeconds(k);
            double el = elevation(s, ti, lat, lon, hKm);
            if (el > peakEl) {
                peakEl = el;
                peak = ti;
            }
        }
        double[] r = look(s, rise, lat, lon, hKm);
        double[] p = look(s, peak, lat, lon, hKm);
        double[] st = look(s, set, lat, lon, hKm);
        String quality = peakEl >= 60 ? "excellent" : peakEl >= 30 ? "good" : "low";
        return new Pass(rise, GeoMath.round(r[0], 1), ObserverMath.compass(r[0]),
                peak, GeoMath.round(p[1], 1), GeoMath.round(p[0], 1), ObserverMath.compass(p[0]),
                set, GeoMath.round(st[0], 1), ObserverMath.compass(st[0]),
                span, quality, inProgress);
    }

    private Instant crossing(Satellite s, Instant a, Instant b, double lat, double lon, double hKm, double minEl) {
        boolean aAbove = elevation(s, a, lat, lon, hKm) >= minEl;
        while (Duration.between(a, b).toMillis() > 1000) {
            Instant mid = a.plusMillis(Duration.between(a, b).toMillis() / 2);
            boolean midAbove = elevation(s, mid, lat, lon, hKm) >= minEl;
            if (midAbove == aAbove) {
                a = mid;
            } else {
                b = mid;
            }
        }
        return b.truncatedTo(ChronoUnit.SECONDS);
    }

    private double[] look(Satellite s, Instant t, double lat, double lon, double hKm) {
        OrbitPropagator.State st = propagator.state(s, t);
        return ObserverMath.lookAngles(lat, lon, hKm, st.latDeg(), st.lonDeg(), st.altKm());
    }

    private double elevation(Satellite s, Instant t, double lat, double lon, double hKm) {
        return look(s, t, lat, lon, hKm)[1];
    }
}
