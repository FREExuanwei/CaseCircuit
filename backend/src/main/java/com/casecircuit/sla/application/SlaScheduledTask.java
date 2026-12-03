package com.casecircuit.sla.application;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@Profile(PhaseTwoConfiguration.PROFILE)
@ConditionalOnProperty(name = "casecircuit.sla.scheduler.enabled", havingValue = "true", matchIfMissing = true)
class SlaScheduledTask {
    private final SlaScheduler scheduler;

    SlaScheduledTask(SlaScheduler scheduler) { this.scheduler = scheduler; }

    @Scheduled(fixedDelayString = "${casecircuit.sla.scheduler.delay:30s}", initialDelayString = "${casecircuit.sla.scheduler.delay:30s}")
    void checkDueCycles() { scheduler.runOnce(); }
}
