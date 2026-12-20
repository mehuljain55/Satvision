package com.satvision.locationservice;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.satvision.locationservice.domain.Zone;
import com.satvision.locationservice.etl.EtlReport;
import com.satvision.locationservice.etl.EtlService;
import com.satvision.locationservice.service.PositionTickService;
import com.satvision.locationservice.service.SatelliteService;
import com.satvision.locationservice.service.SkyService;
import com.satvision.locationservice.service.TrackingService;
import com.satvision.locationservice.service.ZoneService;
import com.satvision.locationservice.store.KeyValueStore;

/**
 * The whole pipeline in the default in-memory mode, with no Redis and no network. CelesTrak points at a closed
 * port, so the ETL loads the bundled fallback TLEs.
 */
@SpringBootTest(properties = {
        "satvision.store.type=memory",
        "satvision.source.base-url=http://127.0.0.1:9/unreachable",
        "satvision.source.timeout=2s",
        "satvision.etl.run-on-startup=false",
        "satvision.positions.enabled=true",
        "satvision.positions.tick-ms=3600000",
        "satvision.etl.cron=-" })
class InMemoryEndToEndTest {

    @Autowired KeyValueStore store;
    @Autowired EtlService etl;
    @Autowired PositionTickService tick;
    @Autowired SatelliteService satellites;
    @Autowired TrackingService tracking;
    @Autowired ZoneService zones;
    @Autowired SkyService sky;

    @Test
    void fullFlowWorksInMemory() {
        assertThat(store.type()).isEqualTo("memory");

        EtlReport report = etl.run("test");
        assertThat(report.status()).isEqualTo("DEGRADED"); // fallback data, as expected offline
        assertThat(report.groups()).allMatch(g -> g.source().equals("fallback"));
        assertThat(report.totalSatellites()).isGreaterThan(100);

        assertThat(satellites.search("iss", null, null, 0, 10).items())
                .anyMatch(s -> s.id() == 25544);
        assertThat(satellites.groups()).anyMatch(g -> g.id().equals("stations") && g.count() > 0);

        tick.tick(); // writes live positions + geo index into the in-memory store
        assertThat(satellites.positions("stations", null, null).count()).isGreaterThan(0);
        assertThat(zones.zones().zones()).anyMatch(z -> z.id() == Zone.LEO && z.liveCount() > 0);

        tracking.follow(25544, 5);
        tick.tick();
        var track = tracking.track(25544, null, 10, 20, 60);
        assertThat(track.points()).hasSize(31);
        assertThat(track.points().get(track.nowIndex()).label()).isEqualTo("now");
        assertThat(track.recordedTrail()).isNotEmpty();
        assertThat(track.followingUntil()).isAfter(Instant.now());

        var iss = satellites.position(25544, null);
        var overhead = sky.overhead(iss.lat(), iss.lon(), 0, 10, "stations", null, 10);
        assertThat(overhead.satellites()).anyMatch(s -> s.id() == 25544 && s.elevationDeg() > 80);
        var region = zones.region(iss.lat(), iss.lon(), 500, 0, 2000, "stations", 10);
        assertThat(region.hits()).anyMatch(h -> h.position().id() == 25544);
    }
}
