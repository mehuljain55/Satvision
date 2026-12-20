package com.satvision.locationservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

import com.satvision.locationservice.orbit.ObserverMath;

class ObserverMathTest {

    @Test
    void satelliteStraightOverheadIsAtNinetyDegrees() {
        double[] look = ObserverMath.lookAngles(28.6, 77.2, 0.2, 28.6, 77.2, 420);
        assertThat(look[1]).isCloseTo(90, within(0.01));
        assertThat(look[2]).isCloseTo(419.8, within(0.5));
    }

    @Test
    void satelliteToTheNorthHasAzimuthNear0AndToTheEastNear90() {
        assertThat(ObserverMath.lookAngles(0, 0, 0, 5, 0, 500)[0]).isCloseTo(0, within(0.5));
        assertThat(ObserverMath.lookAngles(0, 0, 0, 0, 5, 500)[0]).isCloseTo(90, within(0.5));
        assertThat(ObserverMath.compass(47)).isEqualTo("NE");
        assertThat(ObserverMath.compass(359)).isEqualTo("N");
    }

    @Test
    void farSatelliteIsBelowHorizon() {
        assertThat(ObserverMath.lookAngles(0, 0, 0, 0, 120, 500)[1]).isNegative();
    }
}
