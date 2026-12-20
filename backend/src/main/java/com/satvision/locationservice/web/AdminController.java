package com.satvision.locationservice.web;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.satvision.locationservice.dto.Responses.GroupSummary;
import com.satvision.locationservice.etl.EtlReport;
import com.satvision.locationservice.etl.EtlService;
import com.satvision.locationservice.service.PositionStreamHub;
import com.satvision.locationservice.service.SatelliteService;
import com.satvision.locationservice.store.KeyValueStore;

@RestController
@RequestMapping("/api")
public class AdminController {

    private final SatelliteService satellites;
    private final EtlService etl;
    private final PositionStreamHub hub;
    private final KeyValueStore store;

    public AdminController(SatelliteService satellites, EtlService etl, PositionStreamHub hub, KeyValueStore store) {
        this.satellites = satellites;
        this.etl = etl;
        this.hub = hub;
        this.store = store;
    }

    /** Filter chips: group id, label, colour, count, data source. */
    @GetMapping("/groups")
    public List<GroupSummary> groups() {
        return satellites.groups();
    }

    @GetMapping("/etl/status")
    public Map<String, Object> etlStatus() {
        EtlReport last = etl.lastReport();
        return Map.of("running", etl.isRunning(), "streamSubscribers", hub.subscriberCount(),
                "store", store.type(), "lastRun", last == null ? Map.of() : last);
    }

    /** Run the ETL now, synchronously (takes a few seconds; Starlink is the large group). */
    @PostMapping("/etl/run")
    @ResponseStatus(HttpStatus.OK)
    public EtlReport runEtl() {
        return etl.run("api");
    }
}
