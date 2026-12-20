package com.satvision.locationservice.orbit;

import java.time.Instant;

/**
 * Frame conversions shared by the propagator.
 *
 * Frames used:
 * <ul>
 * <li>ECEF: Earth-centred, Earth-fixed, km (WGS84). Rotates with the Earth.</li>
 * <li>ECI: Earth-centred inertial (TEME-ish, as SGP4 uses), km. Does not rotate with the Earth.</li>
 * <li>Scene: the coordinates the 3D frontend draws in. Earth-fixed, Y-up, unit = one mean Earth radius
 *     (6371 km), aligned with Three.js {@code SphereGeometry} plus an equirectangular texture:
 *     {@code scene = (ecefX, ecefZ, -ecefY) / 6371}.</li>
 * </ul>
 */
public final class GeoMath {

    public static final double EARTH_RADIUS_MEAN_KM = 6371.0;
    public static final double WGS84_A_KM = 6378.137;
    private static final double WGS84_F = 1 / 298.257223563;
    private static final double WGS84_E2 = WGS84_F * (2 - WGS84_F);
    public static final double MU_KM3_S2 = 398600.4418;
    /** Earth rotation rate, rad/s (sidereal). */
    public static final double EARTH_ROTATION_RAD_S = 7.2921150e-5;

    private GeoMath() {
    }

    /** Greenwich mean sidereal time (IAU 1982) in radians, in the range [0, 2π). */
    public static double gmst(Instant t) {
        double jd = t.toEpochMilli() / 86_400_000.0 + 2_440_587.5;
        double tu = (jd - 2_451_545.0) / 36_525.0;
        double sec = 67_310.54841 + (876_600.0 * 3600 + 8_640_184.812866) * tu
                + 0.093104 * tu * tu - 6.2e-6 * tu * tu * tu;
        double deg = ((sec % 86_400.0) / 240.0) % 360.0;
        if (deg < 0) {
            deg += 360.0;
        }
        return Math.toRadians(deg);
    }

    /** Geodetic (WGS84) latitude/longitude in radians plus altitude in km to ECEF km. */
    public static double[] geodeticToEcef(double latRad, double lonRad, double altKm) {
        double sinLat = Math.sin(latRad);
        double n = WGS84_A_KM / Math.sqrt(1 - WGS84_E2 * sinLat * sinLat);
        double cosLat = Math.cos(latRad);
        return new double[] {
                (n + altKm) * cosLat * Math.cos(lonRad),
                (n + altKm) * cosLat * Math.sin(lonRad),
                (n * (1 - WGS84_E2) + altKm) * sinLat };
    }

    /** Rotate ECEF to ECI for the given GMST angle. */
    public static double[] ecefToEci(double[] ecef, double gmst) {
        double c = Math.cos(gmst);
        double s = Math.sin(gmst);
        return new double[] { ecef[0] * c - ecef[1] * s, ecef[0] * s + ecef[1] * c, ecef[2] };
    }

    /** Rotate ECI to ECEF for the given GMST angle. */
    public static double[] eciToEcef(double[] eci, double gmst) {
        double c = Math.cos(gmst);
        double s = Math.sin(gmst);
        return new double[] { eci[0] * c + eci[1] * s, -eci[0] * s + eci[1] * c, eci[2] };
    }

    /**
     * Scene coordinates for a point given as latitude, longitude and altitude, on a sphere of radius 1.
     * This matches Three.js SphereGeometry with an equirectangular Earth texture and no mesh rotation.
     */
    public static double[] toScene(double latDeg, double lonDeg, double altKm) {
        double r = 1 + altKm / EARTH_RADIUS_MEAN_KM;
        double lat = Math.toRadians(latDeg);
        double lon = Math.toRadians(lonDeg);
        return new double[] {
                r * Math.cos(lat) * Math.cos(lon),
                r * Math.sin(lat),
                -r * Math.cos(lat) * Math.sin(lon) };
    }

    /** Spherical latitude/longitude (degrees) and radius (km) of an ECEF vector. */
    public static double[] ecefToSphericalLatLonR(double[] ecef) {
        double r = Math.sqrt(ecef[0] * ecef[0] + ecef[1] * ecef[1] + ecef[2] * ecef[2]);
        double lat = Math.toDegrees(Math.asin(ecef[2] / r));
        double lon = Math.toDegrees(Math.atan2(ecef[1], ecef[0]));
        return new double[] { lat, lon, r };
    }

    /** Normalise a longitude in degrees to [-180, 180). */
    public static double normalizeLonDeg(double lonDeg) {
        double l = ((lonDeg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return l;
    }

    public static double round(double v, int decimals) {
        double f = Math.pow(10, decimals);
        return Math.round(v * f) / f;
    }
}
