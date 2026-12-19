package com.satvision.locationservice.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.satvision.locationservice.config.SatVisionProperties;
import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.dto.Responses.FollowResponse;
import com.satvision.locationservice.dto.Responses.TrackResponse;
import com.satvision.locationservice.dto.Responses.ZoneTransition;
import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.dto.SatelliteSummary;
import com.satvision.locationservice.dto.TrackPoint;
import com.satvision.locationservice.orbit.OrbitPropagator;
import com.satvision.locationservice.repository.TrackingRepository;

/**
 * What happens when a user clicks a satellite:
 * <ul>
 * <li>{@link #track}: time-stamped path from the past into the future with labels, phases, map segments and zone
 *     transitions, ready for a timeline scrubber;</li>
 * <li>{@link #follow}: the server starts recording the live trail in Redis;</li>
 * <li>{@link #trail}: the trail recorded so far.</li>
 * </ul>
 */
@Service
public class TrackingService {

    private final SatelliteService satellites;
    private final OrbitPropagator propagator;
    private final TrackingRepository repo;
    private final SatVisionProperties props;

    public TrackingService(SatelliteService satellites, OrbitPropagator propagator, TrackingRepository repo,
            SatVisionProperties props) {
        this.satellites = satellites;
        this.propagator = propagator;
        this.repo = repo;
        this.props = props;
    }

    /**
     * @param minutesBack  history to include; default is half an orbit
     * @param minutesAhead future to include; default is one full orbit
     * @param stepSeconds  sampling step; default aims at about 240 points
     */
    public TrackResponse track(int id, Instant at, Integer minutesBack, Integer minutesAhead, Integer stepSeconds) {
        Satellite s = satellites.get(id);
        Instant ref = (at == null ? Instant.now() : at).truncatedTo(ChronoUnit.SECONDS);
        int maxMin = props.tracking().maxTrackMinutes();

        int back = clamp(minutesBack != null ? minutesBack : (int) Math.ceil(s.periodMinutes() / 2), 0, maxMin);
        int ahead = clamp(minutesAhead != null ? minutesAhead : (int) Math.ceil(s.periodMinutes()), 0, maxMin);
        int totalSec = (back + ahead) * 60;
        int step = stepSeconds != null ? stepSeconds : Math.max(10, totalSec / 240);
        step = Math.max(step, (int) Math.ceil((double) totalSec / props.tracking().maxTrackPoints()));
        step = Math.max(step, 1);

        Instant from = ref.minusSeconds((long) (back * 60 / step) * step);
        Instant to = ref.plusSeconds((long) (ahead * 60 / step) * step);
        List<SatellitePosition> path = propagator.path(s, from, to, Duration.ofSeconds(step));

        List<TrackPoint> points = new ArrayList<>(path.size());
        List<int[]> segments = new ArrayList<>();
        List<ZoneTransition> transitions = new ArrayList<>();
        int nowIndex = 0;
        int segStart = 0;
        for (int i = 0; i < path.size(); i++) {
            SatellitePosition p = path.get(i);
            long offset = Duration.between(ref, p.t()).getSeconds();
            TrackPoint.Phase phase = offset < 0 ? TrackPoint.Phase.PAST
                    : offset == 0 ? TrackPoint.Phase.NOW : TrackPoint.Phase.FUTURE;
            if (offset == 0) {
                nowIndex = i;
            }
            points.add(new TrackPoint(p.t(), offset, label(offset), phase, p.lat(), p.lon(), p.altKm(),
                    p.speedKmS(), p.x(), p.y(), p.z(), p.zone()));
            if (i > 0) {
                SatellitePosition prev = path.get(i - 1);
                if (Math.abs(p.lon() - prev.lon()) > 180) {
                    segments.add(new int[] { segStart, i - 1 });
                    segStart = i;
                }
                if (p.zone() != prev.zone()) {
                    transitions.add(new ZoneTransition(p.t(), label(offset), prev.zone(), p.zone(), i));
                }
            }
        }
        if (!path.isEmpty()) {
            segments.add(new int[] { segStart, path.size() - 1 });
        }

        double age = SatelliteService.tleAgeDays(s, ref);
        String hint = age < 3 ? "high: TLE is " + age + " days from this time"
                : age < 14 ? "moderate: TLE is " + age + " days from this time (errors of a few km)"
                        : "low: TLE is " + age + " days from this time (errors can reach tens of km or more)";

        return new TrackResponse(SatelliteSummary.of(s), ref, step, nowIndex, points, segments, transitions,
                repo.trail(id), repo.followingUntil(id, Instant.now()).orElse(null), age, hint);
    }

    /** Start (or extend) recording the live trail of a satellite. */
    public FollowResponse follow(int id, Integer minutes) {
        satellites.get(id); // 404 if unknown
        Duration ttl = minutes != null ? Duration.ofMinutes(clamp(minutes, 1, 24 * 60))
                : props.tracking().followTtl();
        Instant until = Instant.now().plus(ttl);
        repo.follow(id, until);
        return new FollowResponse(id, true, until, repo.trail(id).size());
    }

    public FollowResponse unfollow(int id, boolean clearTrail) {
        repo.unfollow(id);
        if (clearTrail) {
            repo.clearTrail(id);
        }
        return new FollowResponse(id, false, null, repo.trail(id).size());
    }

    public List<SatellitePosition> trail(int id) {
        satellites.get(id);
        return repo.trail(id);
    }

    /** "now", "-30 min", "+1 h 15 min", "+45 s". */
    static String label(long offsetSec) {
        if (offsetSec == 0) {
            return "now";
        }
        String sign = offsetSec < 0 ? "-" : "+";
        long a = Math.abs(offsetSec);
        long h = a / 3600;
        long m = (a % 3600) / 60;
        long sec = a % 60;
        StringBuilder sb = new StringBuilder(sign);
        if (h > 0) {
            sb.append(h).append(" h");
        }
        if (m > 0) {
            sb.append(h > 0 ? " " : "").append(m).append(" min");
        }
        if (h == 0 && m == 0) {
            sb.append(sec).append(" s");
        } else if (h == 0 && sec > 0) {
            sb.append(" ").append(sec).append(" s");
        }
        return sb.toString();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
