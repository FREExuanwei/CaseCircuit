package com.casecircuit.notification.application;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@Profile(PhaseTwoConfiguration.PROFILE)
@EnableScheduling
class NotificationScheduling {
    @Configuration(proxyBeanMethods = false)
    @Profile(PhaseTwoConfiguration.PROFILE)
    @ConditionalOnProperty(name = "casecircuit.notification.delivery.enabled", havingValue = "true", matchIfMissing = true)
    static class DeliveryTask {
        private final NotificationDelivery delivery;

        DeliveryTask(NotificationDelivery delivery) { this.delivery = delivery; }

        @Scheduled(fixedDelayString = "${casecircuit.notification.delivery.delay:2s}", initialDelayString = "${casecircuit.notification.delivery.delay:2s}")
        void deliver() { delivery.runOnce(); }
    }
}
