package com.satvision.locationservice.domain;

/** Coarse orbit regime, derived from the TLE during ETL. Handy for filters and colour coding. */
public enum OrbitClass {
    /** Low Earth orbit: apogee below 2,000 km (ISS, Starlink). */
    LEO,
    /** Medium Earth orbit: between LEO and GEO (GPS, Galileo). */
    MEO,
    /** Geosynchronous: period about one sidereal day, near-circular (weather, comms). */
    GEO,
    /** Highly elliptical: eccentricity of 0.25 or more (Molniya and similar). */
    HEO;

    public static OrbitClass classify(double apogeeKm, double periodMinutes, double eccentricity) {
        if (eccentricity >= 0.25) {
            return HEO;
        }
        if (apogeeKm < 2000) {
            return LEO;
        }
        if (periodMinutes > 1300 && periodMinutes < 1600) {
            return GEO;
        }
        return MEO;
    }
}
