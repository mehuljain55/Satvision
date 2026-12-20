package com.satvision.locationservice.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.satvision.locationservice.config.SatVisionProperties;
import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.orbit.OrbitPropagator;
import com.satvision.locationservice.repository.PositionRepository;
import com.satvision.locationservice.repository.TrackingRepository;

/**
 * The "moving position" heartbeat. Every {@code satvision.positions.tick-ms}:
 * <ol>
 * <li>propagate every catalogued satellite to "now",</li>
 * <li>write the snapshot to Redis ({@code sv:pos:latest} hash and {@code sv:pos:geo}),</li>
 * <li>append to the trail of every followed satellite ({@code sv:trail:{id}}),</li>
 * <li>push the snapshot to the SSE subscribers.</li>
 * </ol>
 */
@Service
public class PositionTickService {

    private static final Logger log = LoggerFactory.getLogger(PositionTickService.class);

    private final SatelliteCatalog catalog;
    private final OrbitPropagator propagator;
    private final PositionRepository positions;
    private final TrackingRepository tracking;
    private final PositionStreamHub hub;
    private final SatVisionProperties props;
    private volatile boolean lastTickFailed;

    public PositionTickService(SatelliteCatalog catalog, OrbitPropagator propagator, PositionRepository positions,
            TrackingRepository tracking, PositionStreamHub hub, SatVisionProperties props) {
        this.catalog = catalog;
        this.propagator = propagator;
        this.positions = positions;
        this.tracking = tracking;
        this.hub = hub;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${satvision.positions.tick-ms}", initialDelay = 3000)
    public void tick() {
        if (!props.positions().enabled()) {
            return;
        }
        try {
            catalog.refreshIfChanged();
            Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            List<SatellitePosition> snapshot = new ArrayList<>(catalog.all().size());
            for (Satellite s : catalog.all()) {
                try {
                    snapshot.add(propagator.position(s, now));
                } catch (RuntimeException e) {
                    // decayed or invalid element set: skip this satellite only
                }
            }
            positions.saveLatest(snapshot, now);

            Set<Integer> followed = tracking.activeIds(now);
            if (!followed.isEmpty()) {
                for (SatellitePosition p : snapshot) {
                    if (followed.contains(p.id())) {
                        tracking.appendTrail(p, props.tracking().trailMaxPoints(), props.tracking().followTtl());
                    }
                }
            }
            hub.publish(now, snapshot);
            if (lastTickFailed) {
                log.info("Position tick recovered");
            }
            lastTickFailed = false;
        } catch (RuntimeException e) {
            if (!lastTickFailed) {
                log.warn("Position tick failed (will keep retrying quietly): {}", e.getMessage());
            }
            lastTickFailed = true;
        }
    }
}
