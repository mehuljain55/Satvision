package com.satvision.locationservice.etl;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.satvision.locationservice.domain.OrbitClass;
import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.orbit.GeoMath;

/**
 * ETL transform step: turns raw 3-line TLE text into validated {@link Satellite} entities with derived orbital
 * elements. Pure functions only, so it is easy to unit-test.
 */
public final class TleParser {

    private TleParser() {
    }

    public record ParseResult(List<Satellite> satellites, int fetched, int rejected) {
    }

    public static ParseResult parse(String text, String group, Instant now) {
        List<Satellite> out = new ArrayList<>();
        int fetched = 0;
        int rejected = 0;
        List<String> lines = text.lines().map(String::stripTrailing).filter(l -> !l.isBlank()).toList();
        int i = 0;
        while (i < lines.size()) {
            String name;
            String l1;
            String l2;
            if (lines.get(i).startsWith("1 ") && i + 1 < lines.size() && lines.get(i + 1).startsWith("2 ")) {
                // 2-line format without a name line
                name = null;
                l1 = lines.get(i);
                l2 = lines.get(i + 1);
                i += 2;
            } else if (i + 2 < lines.size() && lines.get(i + 1).startsWith("1 ") && lines.get(i + 2).startsWith("2 ")) {
                name = lines.get(i).strip();
                l1 = lines.get(i + 1);
                l2 = lines.get(i + 2);
                i += 3;
            } else {
                i++; // junk line (e.g. an error message from the source)
                continue;
            }
            fetched++;
            try {
                out.add(toSatellite(name, l1, l2, group, now));
            } catch (RuntimeException e) {
                rejected++;
            }
        }
        return new ParseResult(out, fetched, rejected);
    }

    static Satellite toSatellite(String rawName, String l1, String l2, String group, Instant now) {
        if (l1.length() < 69 || l2.length() < 69) {
            throw new IllegalArgumentException("TLE line too short");
        }
        if (!checksumOk(l1) || !checksumOk(l2)) {
            throw new IllegalArgumentException("TLE checksum mismatch");
        }
        int id = Integer.parseInt(l1.substring(2, 7).strip());
        if (id != Integer.parseInt(l2.substring(2, 7).strip())) {
            throw new IllegalArgumentException("NORAD id mismatch between lines");
        }
        String name = rawName == null || rawName.isBlank() ? "NORAD " + id
                : (rawName.startsWith("0 ") ? rawName.substring(2) : rawName).strip();
        String intl = l1.substring(9, 17).strip();
        Instant epoch = parseEpoch(l1.substring(18, 32).strip());

        double incl = Double.parseDouble(l2.substring(8, 16).strip());
        double raan = Double.parseDouble(l2.substring(17, 25).strip());
        double ecc = Double.parseDouble("0." + l2.substring(26, 33).strip());
        double argp = Double.parseDouble(l2.substring(34, 42).strip());
        double ma = Double.parseDouble(l2.substring(43, 51).strip());
        double n = Double.parseDouble(l2.substring(52, 63).strip());
        if (n <= 0) {
            throw new IllegalArgumentException("Invalid mean motion");
        }

        double nRadS = n * 2 * Math.PI / 86_400.0;
        double a = Math.cbrt(GeoMath.MU_KM3_S2 / (nRadS * nRadS));
        double apogee = a * (1 + ecc) - GeoMath.WGS84_A_KM;
        double perigee = a * (1 - ecc) - GeoMath.WGS84_A_KM;
        double period = 1440.0 / n;

        return new Satellite(id, name, intl, Set.of(group), l1.substring(0, 69), l2.substring(0, 69), epoch,
                incl, ecc, raan, argp, ma, n,
                GeoMath.round(period, 3), GeoMath.round(a, 2), GeoMath.round(apogee, 1),
                GeoMath.round(perigee, 1), OrbitClass.classify(apogee, period, ecc), now);
    }

    /** TLE checksum: sum of digits, '-' counts as 1, modulo 10, must equal column 69. */
    static boolean checksumOk(String line) {
        int sum = 0;
        for (int k = 0; k < 68; k++) {
            char c = line.charAt(k);
            if (Character.isDigit(c)) {
                sum += c - '0';
            } else if (c == '-') {
                sum += 1;
            }
        }
        return Character.isDigit(line.charAt(68)) && sum % 10 == line.charAt(68) - '0';
    }

    /** Epoch format YYDDD.DDDDDDDD; years 57-99 are 19xx, 00-56 are 20xx. */
    static Instant parseEpoch(String s) {
        int yy = Integer.parseInt(s.substring(0, 2));
        int year = yy < 57 ? 2000 + yy : 1900 + yy;
        double doy = Double.parseDouble(s.substring(2));
        long millis = Math.round((doy - 1) * 86_400_000L);
        return LocalDate.of(year, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().plusMillis(millis);
    }
}
