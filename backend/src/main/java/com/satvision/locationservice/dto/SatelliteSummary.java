package com.satvision.locationservice.dto;

import java.time.Instant;
import java.util.Set;

import com.satvision.locationservice.domain.OrbitClass;
import com.satvision.locationservice.domain.Satellite;

/** Lightweight satellite card for search results and lists. */
public record SatelliteSummary(int id, String name, String intlDesignator, Set<String> groups,
        OrbitClass orbitClass, double inclinationDeg, double periodMinutes, double apogeeKm, double perigeeKm,
        Instant tleEpoch) {

    public static SatelliteSummary of(Satellite s) {
        return new SatelliteSummary(s.noradId(), s.name(), s.intlDesignator(), s.groups(), s.orbitClass(),
                s.inclinationDeg(), s.periodMinutes(), s.apogeeKm(), s.perigeeKm(), s.tleEpoch());
    }
}
