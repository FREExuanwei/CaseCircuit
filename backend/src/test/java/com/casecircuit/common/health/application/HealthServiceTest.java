package com.casecircuit.common.health.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.casecircuit.common.health.domain.HealthProbe;
import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailabilityBean;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;

import static org.assertj.core.api.Assertions.assertThat;

class HealthServiceTest {

    private final Instant checkedAt = Instant.parse("2026-11-29T03:00:00Z");
    private final ApplicationAvailabilityBean availability = new ApplicationAvailabilityBean();
    private final HealthService health = new HealthService(availability, Clock.fixed(checkedAt, ZoneOffset.UTC));

    @Test
    void readsCurrentReadinessAndUsesTheInjectedUtcClock() {
        availability.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.REFUSING_TRAFFIC));
        assertThat(health.check(HealthProbe.READINESS).available()).isFalse();

        availability.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.ACCEPTING_TRAFFIC));
        var snapshot = health.check(HealthProbe.READINESS);
        assertThat(snapshot.available()).isTrue();
        assertThat(snapshot.checkedAt()).isEqualTo(checkedAt);
    }

    @Test
    void doesNotTreatALiveButUnreadyApplicationAsReady() {
        availability.onApplicationEvent(new AvailabilityChangeEvent<>(this, LivenessState.CORRECT));
        availability.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.REFUSING_TRAFFIC));

        assertThat(health.check(HealthProbe.LIVENESS).available()).isTrue();
        assertThat(health.check(HealthProbe.READINESS).available()).isFalse();
    }
}
