package com.satvision.locationservice.repository;

/**
 * Every Redis key the service uses. Prefix {@code sv:} keeps it apart from anything else in the same Redis.
 *
 * <pre>
 * sv:sat:{id}               STRING  JSON Satellite entity (TTL = satvision.etl.entity-ttl)
 * sv:group:{group}          SET     NORAD ids in a CelesTrak group
 * sv:groups                 HASH    group id -> JSON GroupSummary (count, source, updatedAt)
 * sv:idx:name               ZSET    "lower-case name|id" (score 0) for prefix and substring search
 * sv:catalog:version        STRING  incremented after each ETL load; position tick reloads on change
 * sv:pos:latest             HASH    id -> JSON SatellitePosition from the latest tick
 * sv:pos:computedAt         STRING  ISO instant of the latest tick
 * sv:pos:geo                GEO     sub-satellite points (lon/lat) of the latest tick, for 3D region queries
 * sv:track:active           ZSET    followed satellite ids, score = follow-until epoch millis
 * sv:trail:{id}             LIST    JSON SatellitePosition, recorded each tick while followed (capped)
 * sv:orbit:{id}:{epoch}:{n} STRING  JSON list of ECI points for one revolution (TTL 10 min)
 * sv:etl:last               STRING  JSON EtlReport of the latest run
 * sv:etl:lock               STRING  SET NX lock so only one instance runs the ETL at a time
 * </pre>
 */
public final class RedisKeys {

    public static final String PREFIX = "sv:";
    public static final String GROUPS = PREFIX + "groups";
    public static final String NAME_INDEX = PREFIX + "idx:name";
    public static final String CATALOG_VERSION = PREFIX + "catalog:version";
    public static final String POS_LATEST = PREFIX + "pos:latest";
    public static final String POS_COMPUTED_AT = PREFIX + "pos:computedAt";
    public static final String POS_GEO = PREFIX + "pos:geo";
    public static final String TRACK_ACTIVE = PREFIX + "track:active";
    public static final String ETL_LAST = PREFIX + "etl:last";
    public static final String ETL_LOCK = PREFIX + "etl:lock";

    private RedisKeys() {
    }

    public static String sat(int id) {
        return PREFIX + "sat:" + id;
    }

    public static String group(String group) {
        return PREFIX + "group:" + group;
    }

    public static String trail(int id) {
        return PREFIX + "trail:" + id;
    }

    public static String orbit(int id, long epochSec, int points) {
        return PREFIX + "orbit:" + id + ":" + epochSec + ":" + points;
    }

    public static String tmp(String key) {
        return key + ":tmp";
    }
}
