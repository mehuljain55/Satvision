package com.satvision.locationservice.web;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.satvision.locationservice.dto.Responses.PositionSnapshot;
import com.satvision.locationservice.service.PositionStreamHub;
import com.satvision.locationservice.service.SatelliteService;

@RestController
@RequestMapping("/api/positions")
public class PositionController {

    private final SatelliteService service;
    private final PositionStreamHub hub;

    public PositionController(SatelliteService service, PositionStreamHub hub) {
        this.service = service;
        this.hub = hub;
    }

    /** Latest tick snapshot from Redis, or computed on demand when {@code at} is given (time travel). */
    @GetMapping
    public PositionSnapshot positions(@RequestParam(required = false) String group,
            @RequestParam(required = false) List<Integer> ids,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant at) {
        return service.positions(group, ids, at);
    }

    /** Server-Sent Events: one "positions" event per tick, filtered to a group or an id list. */
    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam(required = false) String group,
            @RequestParam(required = false) List<Integer> ids) {
        Set<Integer> wanted = new HashSet<>();
        if (ids != null) {
            wanted.addAll(ids);
        }
        if (group != null && !group.isBlank()) {
            wanted.addAll(service.idsFor(group));
            if (wanted.isEmpty()) {
                wanted.add(-1); // known group with no positions yet: subscribe to nothing rather than to everything
            }
        }
        return hub.subscribe(wanted);
    }
}
