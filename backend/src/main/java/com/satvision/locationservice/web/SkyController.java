package com.satvision.locationservice.web;

import java.time.Instant;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.satvision.locationservice.dto.SkyDtos.PassesResponse;
import com.satvision.locationservice.dto.SkyDtos.SkyResponse;
import com.satvision.locationservice.service.SkyService;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** Observer-based queries. The frontend passes the user's GPS location (navigator.geolocation). */
@RestController
@RequestMapping("/api/sky")
@Validated
public class SkyController {

    private final SkyService sky;

    public SkyController(SkyService sky) {
        this.sky = sky;
    }

    /** Satellites above the user's horizon right now (or at {@code at}), highest first. */
    @GetMapping("/overhead")
    public SkyResponse overhead(
            @RequestParam @DecimalMin("-90") @DecimalMax("90") double lat,
            @RequestParam @DecimalMin("-180") @DecimalMax("180") double lon,
            @RequestParam(defaultValue = "0") @DecimalMin("-500") @DecimalMax("9000") double heightM,
            @RequestParam(defaultValue = "10") @DecimalMin("-5") @DecimalMax("90") double minElevation,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant at,
            @RequestParam(defaultValue = "200") @Min(1) @Max(5000) int limit) {
        return sky.overhead(lat, lon, heightM, minElevation, group, at, limit);
    }

    /** When a given satellite will pass over the user next. */
    @GetMapping("/passes/{id}")
    public PassesResponse passes(@PathVariable int id,
            @RequestParam @DecimalMin("-90") @DecimalMax("90") double lat,
            @RequestParam @DecimalMin("-180") @DecimalMax("180") double lon,
            @RequestParam(defaultValue = "0") @DecimalMin("-500") @DecimalMax("9000") double heightM,
            @RequestParam(defaultValue = "10") @DecimalMin("0") @DecimalMax("90") double minElevation,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(defaultValue = "24") @Min(1) @Max(72) int hours) {
        return sky.passes(id, lat, lon, heightM, minElevation, from, hours);
    }
}
