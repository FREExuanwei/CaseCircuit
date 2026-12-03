package com.casecircuit.attachment.application;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Profile("mysql")
@ConditionalOnProperty(name = "casecircuit.attachments.scheduler.enabled", havingValue = "true", matchIfMissing = true)
class AttachmentScheduledTask {
    private final AttachmentMaintenance maintenance;

    AttachmentScheduledTask(AttachmentMaintenance maintenance) { this.maintenance = maintenance; }

    @Scheduled(fixedDelayString = "${casecircuit.attachments.scheduler.delay:15s}",
            initialDelayString = "${casecircuit.attachments.scheduler.delay:15s}")
    void maintain() { maintenance.runOnce(); }
}
