package com.satvision.locationservice.dto;

import com.satvision.locationservice.domain.Satellite;

/**
 * Info-panel payload: the full entity plus where it is right now.
 *
 * @param tleAgeDays days between the TLE epoch and the position time; above about 7 days, accuracy drops noticeably
 */
public record SatelliteDetail(Satellite satellite, SatellitePosition position, double tleAgeDays) {
}
