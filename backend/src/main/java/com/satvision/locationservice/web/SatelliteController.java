package com.satvision.locationservice.web;

import java.time.Instant;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.satvision.locationservice.domain.OrbitClass;
import com.satvision.locationservice.dto.Responses.CatalogResponse;
import com.satvision.locationservice.dto.Responses.OrbitResponse;
import com.satvision.locationservice.dto.Responses.PageResponse;
import com.satvision.locationservice.dto.Responses.TrackResponse;
import com.satvision.locationservice.dto.SatelliteDetail;
import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.dto.SatelliteSummary;
import com.satvision.locationservice.service.SatelliteService;
import com.satvision.locationservice.service.TrackingService;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@RequestMapping("/api/satellites")
@Validated
public class SatelliteController {

    private final SatelliteService service;
    private final TrackingService tracking;

    public SatelliteController(SatelliteService service, TrackingService tracking) {
        this.service = service;
        this.tracking = tracking;
    }

    /** Catalogue with TLEs, for client-side propagation (satellite.js). */
    @GetMapping
    public CatalogResponse catalog(@RequestParam(required = false) String group) {
        return service.catalog(group);
    }

    @GetMapping("/search")
    public PageResponse<SatelliteSummary> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) OrbitClass orbitClass,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(200) int size) {
        return service.search(q, group, orbitClass, page, size);
    }

    @GetMapping("/{id}")
    public SatelliteDetail detail(@PathVariable int id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant at) {
        return service.detail(id, at);
    }

    @GetMapping("/{id}/position")
    public SatellitePosition position(@PathVariable int id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant at) {
        return service.position(id, at);
    }

    /** Click on a satellite: past and future path, with labels for a timeline UI. */
    @GetMapping("/{id}/track")
    public TrackResponse track(@PathVariable int id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant at,
            @RequestParam(required = false) @Min(0) Integer minutesBack,
            @RequestParam(required = false) @Min(0) Integer minutesAhead,
            @RequestParam(required = false) @Min(1) @Max(3600) Integer stepSeconds) {
        return tracking.track(id, at, minutesBack, minutesAhead, stepSeconds);
    }

    /** One full revolution as a closed ring for the 3D scene. */
    @GetMapping("/{id}/orbit")
    public OrbitResponse orbit(@PathVariable int id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant at,
            @RequestParam(defaultValue = "180") @Min(16) @Max(720) int points) {
        return service.orbit(id, at, points);
    }
}
