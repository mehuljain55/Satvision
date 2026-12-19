package com.satvision.locationservice.web;

import java.time.Instant;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.satvision.locationservice.domain.Zone;
import com.satvision.locationservice.dto.Responses.PositionSnapshot;
import com.satvision.locationservice.dto.Responses.RegionResponse;
import com.satvision.locationservice.dto.Responses.ZonesResponse;
import com.satvision.locationservice.service.ZoneService;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@RequestMapping("/api/zones")
@Validated
public class ZoneController {

    private final ZoneService zones;

    public ZoneController(ZoneService zones) {
        this.zones = zones;
    }

    /** Zone shells (scene radii, colours) with live counts. */
    @GetMapping
    public ZonesResponse zones() {
        return zones.zones();
    }

    /** Satellites currently inside one zone. */
    @GetMapping("/{zone}/satellites")
    public PositionSnapshot inZone(@PathVariable Zone zone,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant at,
            @RequestParam(defaultValue = "5000") @Min(1) @Max(20000) int limit) {
        return zones.inZone(zone, group, at, limit);
    }

    /** 3D cylinder query: what is above a place, within a ground radius and altitude band. */
    @GetMapping("/region")
    public RegionResponse region(
            @RequestParam @DecimalMin("-90") @DecimalMax("90") double lat,
            @RequestParam @DecimalMin("-180") @DecimalMax("180") double lon,
            @RequestParam(defaultValue = "1000") @DecimalMin("1") @DecimalMax("20000") double radiusKm,
            @RequestParam(defaultValue = "0") double minAltKm,
            @RequestParam(defaultValue = "100000") double maxAltKm,
            @RequestParam(required = false) String group,
            @RequestParam(defaultValue = "200") @Min(1) @Max(5000) int limit) {
        return zones.region(lat, lon, radiusKm, minAltKm, maxAltKm, group, limit);
    }
}
