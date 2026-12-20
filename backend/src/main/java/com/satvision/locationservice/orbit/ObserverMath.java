package com.satvision.locationservice.orbit;

/**
 * Topocentric look angles: how an observer standing at (lat, lon, height) sees a satellite.
 * Elevation 0° = horizon, 90° = straight overhead. Azimuth 0° = North, 90° = East.
 */
public final class ObserverMath {

    private static final String[] COMPASS = { "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW",
            "WSW", "W", "WNW", "NW", "NNW" };

    private ObserverMath() {
    }

    /** @return {azimuthDeg, elevationDeg, rangeKm} */
    public static double[] lookAngles(double obsLatDeg, double obsLonDeg, double obsHeightKm,
            double satLatDeg, double satLonDeg, double satAltKm) {
        double phi = Math.toRadians(obsLatDeg);
        double lam = Math.toRadians(obsLonDeg);
        double[] o = GeoMath.geodeticToEcef(phi, lam, obsHeightKm);
        double[] s = GeoMath.geodeticToEcef(Math.toRadians(satLatDeg), Math.toRadians(satLonDeg), satAltKm);
        double dx = s[0] - o[0];
        double dy = s[1] - o[1];
        double dz = s[2] - o[2];
        double sinPhi = Math.sin(phi);
        double cosPhi = Math.cos(phi);
        double sinLam = Math.sin(lam);
        double cosLam = Math.cos(lam);
        double e = -sinLam * dx + cosLam * dy;
        double n = -sinPhi * cosLam * dx - sinPhi * sinLam * dy + cosPhi * dz;
        double u = cosPhi * cosLam * dx + cosPhi * sinLam * dy + sinPhi * dz;
        double range = Math.sqrt(dx * dx + dy * dy + dz * dz);
        // clamp: straight overhead, rounding can push u/range a hair past 1 and asin would return NaN
        double el = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, u / range))));
        double az = (Math.toDegrees(Math.atan2(e, n)) + 360.0) % 360.0;
        return new double[] { az, el, range };
    }

    /** 16-point compass label for an azimuth, e.g. 47° gives "NE". */
    public static String compass(double azimuthDeg) {
        int idx = (int) Math.round(((azimuthDeg % 360) + 360) % 360 / 22.5) % 16;
        return COMPASS[idx];
    }
}
