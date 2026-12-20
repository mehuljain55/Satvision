package com.satvision.locationservice.web;

import java.util.List;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.satvision.locationservice.dto.Responses.FollowResponse;
import com.satvision.locationservice.dto.SatellitePosition;
import com.satvision.locationservice.service.TrackingService;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** Server-side follow: while followed, every tick appends the live position to the Redis trail. */
@RestController
@RequestMapping("/api/tracking")
@Validated
public class TrackingController {

    private final TrackingService tracking;

    public TrackingController(TrackingService tracking) {
        this.tracking = tracking;
    }

    @PostMapping("/{id}")
    public FollowResponse follow(@PathVariable int id,
            @RequestParam(required = false) @Min(1) @Max(1440) Integer minutes) {
        return tracking.follow(id, minutes);
    }

    @DeleteMapping("/{id}")
    public FollowResponse unfollow(@PathVariable int id,
            @RequestParam(defaultValue = "false") boolean clearTrail) {
        return tracking.unfollow(id, clearTrail);
    }

    @GetMapping("/{id}/trail")
    public List<SatellitePosition> trail(@PathVariable int id) {
        return tracking.trail(id);
    }
}
