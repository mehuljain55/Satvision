package com.satvision.locationservice.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.domain.Zone;
import com.satvision.locationservice.dto.Responses.PositionSnapshot;
import com.satvision.locationservice.dto.Responses.RegionHit;
import com.satvision.locationservice.dto.Responses.RegionResponse;
import com.satvision.locationservice.dto.Responses.ZoneInfo;
import com.satvision.locationservice.dto.Responses.ZonesResponse;
import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.orbit.GeoMath;
import com.satvision.locationservice.repository.PositionRepository;
import com.satvision.locationservice.repository.SatelliteRepository;

/** 3D zones: altitude shells with live occupancy, plus cylinder queries ("what is above this place"). */
@Service
public class ZoneService {

    private final PositionRepository positions;
    private final SatelliteRepository satellites;
    private final SatelliteService satelliteService;

    public ZoneService(PositionRepository positions, SatelliteRepository satellites,
            SatelliteService satelliteService) {
        this.positions = positions;
        this.satellites = satellites;
        this.satelliteService = satelliteService;
    }

    /** All zone shells with scene radii, and how many satellites are in each at the latest tick. */
    public ZonesResponse zones() {
        List<SatellitePosition> latest = positions.allLatest();
        Map<Zone, Long> counts = new EnumMap<>(Zone.class);
        for (Zone z : Zone.values()) {
            counts.put(z, latest.stream().filter(p -> z.orbital() ? p.zone() == z : z.contains(p.altKm())).count());
        }
        List<ZoneInfo> infos = Arrays.stream(Zone.values()).map(z -> new ZoneInfo(z, z.label(), z.innerKm(),
                z.outerKm(), GeoMath.round(z.innerRadius(), 5), GeoMath.round(z.outerRadius(), 5), z.orbital(),
                z.color(), z.description(), counts.get(z))).toList();
        return new ZonesResponse(positions.latestComputedAt().orElse(null), infos);
    }

    /** Satellites currently inside a zone (orbital zone or radiation belt), optionally within a group. */
    public PositionSnapshot inZone(Zone zone, String group, Instant at, int limit) {
        PositionSnapshot snap = satelliteService.positions(group, null, at);
        List<SatellitePosition> in = snap.positions().stream()
                .filter(p -> zone.orbital() ? p.zone() == zone : zone.contains(p.altKm()))
                .limit(limit)
                .toList();
        return new PositionSnapshot(snap.computedAt(), in.size(), in);
    }

    /**
     * 3D cylinder query: sub-satellite point within {@code radiusKm} of (lat, lon) (Redis GEOSEARCH on the latest
     * tick), then filtered by altitude band and group.
     */
    public RegionResponse region(double lat, double lon, double radiusKm, double minAltKm, double maxAltKm,
            String group, int limit) {
        Map<Integer, Double> near = positions.geoRadius(lat, lon, radiusKm);
        Set<Integer> groupIds = group == null || group.isBlank() ? null : satelliteService.idsFor(group);
        List<Integer> ids = near.keySet().stream()
                .filter(id -> groupIds == null || groupIds.contains(id))
                .toList();
        Map<Integer, SatellitePosition> pos = positions.latest(ids).stream()
                .collect(Collectors.toMap(SatellitePosition::id, Function.identity()));
        List<Integer> inBand = ids.stream()
                .filter(id -> pos.containsKey(id))
                .filter(id -> pos.get(id).altKm() >= minAltKm && pos.get(id).altKm() <= maxAltKm)
                .limit(limit)
                .toList();
        Map<Integer, String> names = new HashMap<>();
        for (Satellite s : satellites.findAllById(inBand)) {
            names.put(s.noradId(), s.name());
        }
        List<RegionHit> hits = new ArrayList<>(inBand.size());
        for (Integer id : inBand) {
            hits.add(new RegionHit(pos.get(id), names.get(id), GeoMath.round(near.get(id), 1)));
        }
        return new RegionResponse(positions.latestComputedAt().orElse(null), lat, lon, radiusKm, minAltKm, maxAltKm,
                hits.size(), hits);
    }
}
