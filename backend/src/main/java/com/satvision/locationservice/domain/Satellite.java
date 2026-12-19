package com.satvision.locationservice.domain;

import java.time.Instant;
import java.util.Set;

/**
 * Satellite entity: one catalogued object with its latest TLE and the orbital elements derived from it.
 * Stored in Redis as JSON under {@code sv:sat:{noradId}}.
 *
 * @param noradId             NORAD catalogue number, the primary key (25544 = ISS)
 * @param name                object name as published by CelesTrak, e.g. "ISS (ZARYA)"
 * @param intlDesignator      COSPAR international designator, e.g. "98067A"
 * @param groups              CelesTrak groups this object belongs to (stations, starlink, gps-ops, ...)
 * @param tleLine1            TLE line 1 (69 chars), usable directly by satellite.js
 * @param tleLine2            TLE line 2 (69 chars)
 * @param tleEpoch            instant the TLE elements are referenced to (accuracy degrades away from it)
 * @param inclinationDeg      orbital inclination in degrees
 * @param eccentricity        orbital eccentricity (0 = circular)
 * @param raanDeg             right ascension of the ascending node in degrees
 * @param argPerigeeDeg       argument of perigee in degrees
 * @param meanAnomalyDeg      mean anomaly at epoch in degrees
 * @param meanMotionRevPerDay revolutions per day
 * @param periodMinutes       orbital period in minutes
 * @param semiMajorAxisKm     semi-major axis in km
 * @param apogeeKm            apogee altitude above the equatorial radius, km
 * @param perigeeKm           perigee altitude above the equatorial radius, km
 * @param orbitClass          LEO / MEO / GEO / HEO
 * @param updatedAt           when the ETL last wrote this record
 */
public record Satellite(
        int noradId,
        String name,
        String intlDesignator,
        Set<String> groups,
        String tleLine1,
        String tleLine2,
        Instant tleEpoch,
        double inclinationDeg,
        double eccentricity,
        double raanDeg,
        double argPerigeeDeg,
        double meanAnomalyDeg,
        double meanMotionRevPerDay,
        double periodMinutes,
        double semiMajorAxisKm,
        double apogeeKm,
        double perigeeKm,
        OrbitClass orbitClass,
        Instant updatedAt) {

    public Satellite withGroups(Set<String> newGroups) {
        return new Satellite(noradId, name, intlDesignator, newGroups, tleLine1, tleLine2, tleEpoch,
                inclinationDeg, eccentricity, raanDeg, argPerigeeDeg, meanAnomalyDeg, meanMotionRevPerDay,
                periodMinutes, semiMajorAxisKm, apogeeKm, perigeeKm, orbitClass, updatedAt);
    }
}
