package com.satvision.locationservice.dto;

import java.util.List;
import java.util.Set;

import com.satvision.locationservice.domain.OrbitClass;
import com.satvision.locationservice.domain.Satellite;

/**
 * Minimal record for client-side propagation with satellite.js:
 * {@code satellite.twoline2satrec(tle[0], tle[1])}.
 */
public record CatalogItem(int id, String name, Set<String> groups, OrbitClass orbitClass, List<String> tle) {

    public static CatalogItem of(Satellite s) {
        return new CatalogItem(s.noradId(), s.name(), s.groups(), s.orbitClass(),
                List.of(s.tleLine1(), s.tleLine2()));
    }
}
