package com.satvision.locationservice.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TrackLabelTest {

    @Test
    void humanFriendlyOffsets() {
        assertThat(TrackingService.label(0)).isEqualTo("now");
        assertThat(TrackingService.label(-45)).isEqualTo("-45 s");
        assertThat(TrackingService.label(-1800)).isEqualTo("-30 min");
        assertThat(TrackingService.label(4500)).isEqualTo("+1 h 15 min");
        assertThat(TrackingService.label(3600)).isEqualTo("+1 h");
        assertThat(TrackingService.label(90)).isEqualTo("+1 min 30 s");
    }
}
