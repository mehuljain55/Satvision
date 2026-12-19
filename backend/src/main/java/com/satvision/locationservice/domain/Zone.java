package com.satvision.locationservice.domain;

import com.satvision.locationservice.orbit.GeoMath;

/**
 * 3D altitude zones (spherical shells around the Earth). The frontend can draw each one as a translucent
 * sphere of radius {@link #innerRadius()} or {@link #outerRadius()} in scene units (Earth radius = 1).
 *
 * Orbital zones ({@code orbital = true}) do not overlap, so every satellite is in exactly one of them at any instant.
 * Radiation belts ({@code orbital = false}) are informational overlays that overlap the orbital zones.
 */
public enum Zone {
    LEO("Low Earth Orbit", 160, 2_000, true, "#4FC3F7",
            "ISS, Starlink, Earth observation. A full orbit takes about 90 to 120 min."),
    MEO("Medium Earth Orbit", 2_000, 35_586, true, "#81C784",
            "Navigation constellations (GPS about 20,200 km, Galileo about 23,222 km)."),
    GEO("Geostationary Belt", 35_586, 35_986, true, "#FFB74D",
            "35,786 km ± 200 km: appears fixed above the equator (weather, TV, comms)."),
    HEO("High / Beyond GEO", 35_986, 400_000, true, "#E57373",
            "Above the GEO belt: graveyard orbits, the apogees of highly elliptical orbits."),
    INNER_VAN_ALLEN("Inner Van Allen Belt", 1_000, 6_000, false, "#BA68C8",
            "Trapped high-energy protons. Satellites minimise their time here."),
    OUTER_VAN_ALLEN("Outer Van Allen Belt", 13_000, 60_000, false, "#9575CD",
            "Trapped electrons. Varies strongly with solar activity.");

    private final String label;
    private final double innerKm;
    private final double outerKm;
    private final boolean orbital;
    private final String color;
    private final String description;

    Zone(String label, double innerKm, double outerKm, boolean orbital, String color, String description) {
        this.label = label;
        this.innerKm = innerKm;
        this.outerKm = outerKm;
        this.orbital = orbital;
        this.color = color;
        this.description = description;
    }

    /** Orbital zone for an altitude (anything below 2,000 km, including re-entering objects, counts as LEO). */
    public static Zone ofAltitude(double altKm) {
        if (altKm < LEO.outerKm) {
            return LEO;
        }
        if (altKm < MEO.outerKm) {
            return MEO;
        }
        if (altKm < GEO.outerKm) {
            return GEO;
        }
        return HEO;
    }

    public boolean contains(double altKm) {
        return altKm >= innerKm && altKm < outerKm;
    }

    public String label() {
        return label;
    }

    public double innerKm() {
        return innerKm;
    }

    public double outerKm() {
        return outerKm;
    }

    public boolean orbital() {
        return orbital;
    }

    public String color() {
        return color;
    }

    public String description() {
        return description;
    }

    public double innerRadius() {
        return 1 + innerKm / GeoMath.EARTH_RADIUS_MEAN_KM;
    }

    public double outerRadius() {
        return 1 + outerKm / GeoMath.EARTH_RADIUS_MEAN_KM;
    }
}
