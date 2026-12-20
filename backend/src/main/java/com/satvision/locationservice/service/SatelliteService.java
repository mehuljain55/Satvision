package com.satvision.locationservice.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.satvision.locationservice.config.SatVisionProperties;
import com.satvision.locationservice.domain.OrbitClass;
import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.dto.CatalogItem;
import com.satvision.locationservice.dto.Responses.CatalogResponse;
import com.satvision.locationservice.dto.Responses.GroupSummary;
import com.satvision.locationservice.dto.Responses.OrbitResponse;
import com.satvision.locationservice.dto.Responses.PageResponse;
import com.satvision.locationservice.dto.Responses.PositionSnapshot;
import com.satvision.locationservice.dto.SatelliteDetail;
import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.dto.SatelliteSummary;
import com.satvision.locationservice.orbit.GeoMath;
import com.satvision.locationservice.orbit.OrbitPropagator;
import com.satvision.locationservice.repository.PositionRepository;
import com.satvision.locationservice.repository.SatelliteRepository;

/** Catalogue, search, detail, positions and orbit rings. */
@Service
public class SatelliteService {

    private final SatelliteRepository repo;
    private final PositionRepository positions;
    private final OrbitPropagator propagator;
    private final SatVisionProperties props;

    public SatelliteService(SatelliteRepository repo, PositionRepository positions, OrbitPropagator propagator,
            SatVisionProperties props) {
        this.repo = repo;
        this.positions = positions;
        this.propagator = propagator;
        this.props = props;
    }

    public Satellite get(int id) {
        return repo.findById(id).orElseThrow(() -> new NotFoundException("Satellite " + id + " not found"));
    }

    // ---- groups & catalogue -----------------------------------------------------------------------------------

    public List<GroupSummary> groups() {
        var stored = repo.groupSummaries();
        return props.source().groups().stream()
                .map(g -> stored.getOrDefault(g.id(), new GroupSummary(g.id(), g.label(), g.color(), 0, null, null)))
                .toList();
    }

    public CatalogResponse catalog(String group) {
        List<Satellite> sats = repo.findAllById(idsFor(group));
        List<CatalogItem> items = sats.stream()
                .sorted(Comparator.comparing(Satellite::name))
                .map(CatalogItem::of)
                .toList();
        return new CatalogResponse(group == null ? "all" : group, items.size(), Instant.now(), items);
    }

    // ---- search -----------------------------------------------------------------------------------------------

    /**
     * Search by name (prefix matches first, then substring) or by NORAD id, with optional group and orbit
     * class filters.
     */
    public PageResponse<SatelliteSummary> search(String q, String group, OrbitClass orbitClass, int page, int size) {
        List<Satellite> candidates;
        String query = q == null ? "" : q.strip();
        if (query.isEmpty()) {
            candidates = repo.findAllById(idsFor(group)).stream()
                    .sorted(Comparator.comparing(Satellite::name)).toList();
        } else {
            List<Integer> ids = new ArrayList<>();
            if (query.matches("\\d{1,9}")) {
                ids.add(Integer.parseInt(query)); // exact NORAD id first
            }
            ids.addAll(repo.searchIds(query));
            candidates = repo.findAllById(new java.util.LinkedHashSet<>(ids));
        }
        List<SatelliteSummary> filtered = candidates.stream()
                .filter(s -> group == null || s.groups().contains(group))
                .filter(s -> orbitClass == null || s.orbitClass() == orbitClass)
                .map(SatelliteSummary::of)
                .toList();
        int from = Math.min(page * size, filtered.size());
        int to = Math.min(from + size, filtered.size());
        return new PageResponse<>(filtered.subList(from, to), filtered.size(), page, size);
    }

    // ---- positions --------------------------------------------------------------------------------------------

    public SatelliteDetail detail(int id, Instant at) {
        Satellite s = get(id);
        Instant t = at == null ? Instant.now() : at;
        return new SatelliteDetail(s, propagator.position(s, t), tleAgeDays(s, t));
    }

    public SatellitePosition position(int id, Instant at) {
        return propagator.position(get(id), at == null ? Instant.now() : at);
    }

    /**
     * Positions for a group or an id list. Without {@code at}, it serves the latest tick snapshot from Redis
     * (fast). With {@code at}, used for time travel or the time slider, it propagates on demand.
     */
    public PositionSnapshot positions(String group, Collection<Integer> ids, Instant at) {
        Set<Integer> wanted = ids != null && !ids.isEmpty() ? new HashSet<>(ids) : idsFor(group);
        if (at == null) {
            var computedAt = positions.latestComputedAt();
            if (computedAt.isPresent()) {
                List<SatellitePosition> list = positions.latest(wanted);
                return new PositionSnapshot(computedAt.get(), list.size(), list);
            }
            at = Instant.now();
        }
        Instant t = at.truncatedTo(ChronoUnit.MILLIS);
        List<SatellitePosition> list = new ArrayList<>(wanted.size());
        for (Satellite s : repo.findAllById(wanted)) {
            try {
                list.add(propagator.position(s, t));
            } catch (RuntimeException e) {
                // skip satellites whose elements cannot be propagated to this time
            }
        }
        return new PositionSnapshot(t, list.size(), list);
    }

    // ---- orbit ring -------------------------------------------------------------------------------------------

    public OrbitResponse orbit(int id, Instant at, int points) {
        Satellite s = get(id);
        Instant t = at == null ? Instant.now() : at;
        long epochSec = s.tleEpoch().getEpochSecond();
        List<double[]> eci = positions.cachedOrbit(id, epochSec, points).orElseGet(() -> {
            List<double[]> ring = propagator.orbitEci(s, t, points);
            positions.cacheOrbit(id, epochSec, points, ring, Duration.ofMinutes(10));
            return ring;
        });
        double gmst = GeoMath.gmst(t);
        List<double[]> scene = new ArrayList<>(eci.size());
        List<double[]> eciRounded = new ArrayList<>(eci.size());
        for (double[] p : eci) {
            double[] ecef = GeoMath.eciToEcef(p, gmst);
            double r = GeoMath.EARTH_RADIUS_MEAN_KM;
            scene.add(new double[] { GeoMath.round(ecef[0] / r, 6), GeoMath.round(ecef[2] / r, 6),
                    GeoMath.round(-ecef[1] / r, 6) });
            eciRounded.add(new double[] { GeoMath.round(p[0], 3), GeoMath.round(p[1], 3), GeoMath.round(p[2], 3) });
        }
        return new OrbitResponse(id, t, s.periodMinutes(), scene.size(), scene, eciRounded,
                GeoMath.round(gmst, 8), GeoMath.EARTH_ROTATION_RAD_S);
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    public Set<Integer> idsFor(String group) {
        if (group != null && !group.isBlank()) {
            boolean known = props.source().groups().stream().anyMatch(g -> g.id().equals(group));
            if (!known) {
                throw new NotFoundException("Unknown group '" + group + "'");
            }
            return repo.groupIds(group);
        }
        Set<Integer> all = new HashSet<>();
        props.source().groups().forEach(g -> all.addAll(repo.groupIds(g.id())));
        return all;
    }

    static double tleAgeDays(Satellite s, Instant t) {
        return GeoMath.round(Math.abs(Duration.between(s.tleEpoch(), t).toMinutes()) / 1440.0, 2);
    }
}
