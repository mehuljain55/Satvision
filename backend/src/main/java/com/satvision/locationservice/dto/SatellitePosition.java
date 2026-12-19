package com.satvision.locationservice.dto;

import java.time.Instant;

import com.satvision.locationservice.domain.Zone;

/**
 * Where a satellite is at instant {@code t}.
 *
 * @param id       NORAD id
 * @param t        instant the position is computed for (UTC)
 * @param lat      geodetic latitude, degrees [-90, 90]
 * @param lon      longitude, degrees [-180, 180)
 * @param altKm    altitude above the WGS84 ellipsoid, km
 * @param speedKmS inertial speed, km/s
 * @param x        scene X (Earth radii, Three.js Y-up, Earth-fixed)
 * @param y        scene Y (towards the North Pole)
 * @param z        scene Z
 * @param zone     orbital altitude zone at this instant (LEO / MEO / GEO / HEO)
 */
public record SatellitePosition(int id, Instant t, double lat, double lon, double altKm, double speedKmS,
        double x, double y, double z, Zone zone) {
}
