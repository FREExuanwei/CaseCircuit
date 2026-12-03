package com.casecircuit.common.health.application;

import java.time.Clock;

import com.casecircuit.common.health.domain.HealthProbe;
import com.casecircuit.common.health.domain.HealthSnapshot;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.stereotype.Service;

@Service
public class HealthService {

    private final ApplicationAvailability availability;
    private final Clock clock;

    public HealthService(ApplicationAvailability availability, Clock clock) {
        this.availability = availability;
        this.clock = clock;
    }

    public HealthSnapshot check(HealthProbe probe) {
        boolean available = switch (probe) {
            case READINESS -> availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC;
            case LIVENESS -> availability.getLivenessState() == LivenessState.CORRECT;
        };
        return new HealthSnapshot(available, clock.instant());
    }
}
