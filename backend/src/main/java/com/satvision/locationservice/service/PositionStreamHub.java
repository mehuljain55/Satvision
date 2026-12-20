package com.satvision.locationservice.service;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.satvision.locationservice.dto.Responses.PositionSnapshot;
import com.satvision.locationservice.dto.SatellitePosition;

/** Fan-out of each position tick to the Server-Sent Events subscribers, filtered per subscriber. */
@Component
public class PositionStreamHub {

    private record Subscriber(SseEmitter emitter, Set<Integer> ids) {
    }

    private final List<Subscriber> subscribers = new CopyOnWriteArrayList<>();

    /** @param ids the satellites this client wants; an empty set means all of them */
    public SseEmitter subscribe(Set<Integer> ids) {
        SseEmitter emitter = new SseEmitter(0L); // no timeout; the client reconnects automatically
        Subscriber sub = new Subscriber(emitter, ids);
        subscribers.add(sub);
        emitter.onCompletion(() -> subscribers.remove(sub));
        emitter.onTimeout(() -> subscribers.remove(sub));
        emitter.onError(e -> subscribers.remove(sub));
        return emitter;
    }

    public int subscriberCount() {
        return subscribers.size();
    }

    public void publish(Instant computedAt, List<SatellitePosition> all) {
        for (Subscriber sub : subscribers) {
            List<SatellitePosition> mine = sub.ids().isEmpty() ? all
                    : all.stream().filter(p -> sub.ids().contains(p.id())).toList();
            try {
                sub.emitter().send(SseEmitter.event()
                        .name("positions")
                        .id(computedAt.toString())
                        .data(new PositionSnapshot(computedAt, mine.size(), mine)));
            } catch (IOException | IllegalStateException e) {
                subscribers.remove(sub);
            }
        }
    }
}
