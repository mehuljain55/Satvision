package com.satvision.locationservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.satvision.locationservice.domain.OrbitClass;
import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.domain.Zone;
import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.etl.TleParser;
import com.satvision.locationservice.orbit.GeoMath;
import com.satvision.locationservice.orbit.OrbitPropagator;

/** Physics checks against well-known orbits, using the bundled fallback TLEs (no network, no Redis). */
class OrbitPhysicsTest {

    private final OrbitPropagator propagator = new OrbitPropagator();

    private static List<Satellite> load(String group) throws IOException {
        try (InputStream in = OrbitPhysicsTest.class.getResourceAsStream("/fallback/" + group + ".tle")) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return TleParser.parse(text, group, Instant.now()).satellites();
        }
    }

    private static Satellite byId(List<Satellite> sats, int id) {
        return sats.stream().filter(s -> s.noradId() == id).findFirst().orElseThrow();
    }

    @Test
    void parsesAndDerivesIssElements() throws IOException {
        Satellite iss = byId(load("stations"), 25544);
        assertThat(iss.name()).isEqualTo("ISS (ZARYA)");
        assertThat(iss.inclinationDeg()).isCloseTo(51.6, within(0.2));
        assertThat(iss.periodMinutes()).isBetween(90.0, 95.0);
        assertThat(iss.orbitClass()).isEqualTo(OrbitClass.LEO);
        assertThat(iss.groups()).containsExactly("stations");
    }

    @Test
    void issPositionAltitudeSpeedAndLatitudeAreRealistic() throws IOException {
        Satellite iss = byId(load("stations"), 25544);
        Instant start = iss.tleEpoch().plus(Duration.ofHours(2));
        List<SatellitePosition> path = propagator.path(iss, start, start.plus(Duration.ofMinutes(93)),
                Duration.ofSeconds(30));
        double maxAbsLat = 0;
        for (SatellitePosition p : path) {
            assertThat(p.altKm()).isBetween(370.0, 440.0);
            assertThat(p.speedKmS()).isBetween(7.55, 7.75);
            assertThat(p.lon()).isBetween(-180.0, 180.0);
            assertThat(p.zone()).isEqualTo(Zone.LEO);
            double r = Math.sqrt(p.x() * p.x() + p.y() * p.y() + p.z() * p.z());
            assertThat(r).isCloseTo(1 + p.altKm() / GeoMath.EARTH_RADIUS_MEAN_KM, within(1e-4));
            maxAbsLat = Math.max(maxAbsLat, Math.abs(p.lat()));
        }
        // Over one orbit, the ground track reaches roughly ± the inclination.
        assertThat(maxAbsLat).isBetween(50.0, 52.0);
        // Single-point API agrees with the path API.
        SatellitePosition single = propagator.position(iss, start);
        assertThat(single.speedKmS()).isCloseTo(path.get(0).speedKmS(), within(0.001));
        // Coarse steps must not under-report speed (regression: chord speed between samples 5 min apart).
        List<SatellitePosition> coarse = propagator.path(iss, start, start.plus(Duration.ofMinutes(30)),
                Duration.ofMinutes(5));
        coarse.forEach(p -> assertThat(p.speedKmS()).isBetween(7.55, 7.75));
    }

    @Test
    void gpsIsInMeo() throws IOException {
        Satellite gps = load("gps-ops").get(0);
        assertThat(gps.orbitClass()).isEqualTo(OrbitClass.MEO);
        SatellitePosition p = propagator.position(gps, gps.tleEpoch().plus(Duration.ofHours(1)));
        assertThat(p.altKm()).isBetween(19_500.0, 21_000.0);
        assertThat(p.speedKmS()).isCloseTo(3.87, within(0.1));
        assertThat(p.zone()).isEqualTo(Zone.MEO);
    }

    @Test
    void orbitRingClosesAfterOnePeriod() throws IOException {
        Satellite iss = byId(load("stations"), 25544);
        List<double[]> ring = propagator.orbitEci(iss, iss.tleEpoch(), 180);
        double[] a = ring.get(0);
        double[] b = ring.get(ring.size() - 1);
        double gap = Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2));
        assertThat(gap).isLessThan(150.0); // km: closes up to nodal precession and drag
    }

    @Test
    void rejectsBadChecksum() {
        String good = "ISS (ZARYA)\n"
                + "1 25544U 98067A   26353.38400512  .00003768  00000+0  74167-4 0  9994\n"
                + "2 25544  51.6317 103.4869 0006919 144.9440 215.2005 15.49923112600465\n";
        assertThat(TleParser.parse(good, "stations", Instant.now()).satellites()).hasSize(1);
        String bad = good.replace("600465", "600466");
        TleParser.ParseResult r = TleParser.parse(bad, "stations", Instant.now());
        assertThat(r.satellites()).isEmpty();
        assertThat(r.rejected()).isEqualTo(1);
    }

    @Test
    void zonesAreContiguous() {
        assertThat(Zone.ofAltitude(400)).isEqualTo(Zone.LEO);
        assertThat(Zone.ofAltitude(20_200)).isEqualTo(Zone.MEO);
        assertThat(Zone.ofAltitude(35_786)).isEqualTo(Zone.GEO);
        assertThat(Zone.ofAltitude(40_000)).isEqualTo(Zone.HEO);
        assertThat(Zone.LEO.outerKm()).isEqualTo(Zone.MEO.innerKm());
        assertThat(Zone.MEO.outerKm()).isEqualTo(Zone.GEO.innerKm());
        assertThat(Zone.GEO.outerKm()).isEqualTo(Zone.HEO.innerKm());
    }

    @Test
    void sceneMappingMatchesThreeJsSphere() {
        // lon 0 -> +X, North Pole -> +Y, lon 90E -> -Z
        assertThat(GeoMath.toScene(0, 0, 0)).containsExactly(new double[] { 1, 0, 0 }, within(1e-9));
        assertThat(GeoMath.toScene(90, 0, 0)[1]).isCloseTo(1, within(1e-9));
        assertThat(GeoMath.toScene(0, 90, 0)[2]).isCloseTo(-1, within(1e-9));
    }
}
