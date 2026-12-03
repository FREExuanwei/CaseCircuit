package com.casecircuit.notification.application;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.notification.domain.NotificationType;
import com.casecircuit.notification.persistence.NotificationMapper;
import com.casecircuit.notification.persistence.NotificationMapper.Candidate;
import com.casecircuit.notification.persistence.NotificationMapper.Event;
import com.casecircuit.tenant.persistence.TenantMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class NotificationDelivery {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationDelivery.class);
    private static final int MAX_ATTEMPTS = 8;
    // Phase 4 already stored v1 recipient snapshots in a MySQL TEXT column.
    private static final int MAX_LEGACY_RECIPIENTS = 2000;
    private final NotificationMapper mapper;
    private final TenantMapper tenants;
    private final JsonMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final int batchSize;

    NotificationDelivery(NotificationMapper mapper, TenantMapper tenants, JsonMapper json, Clock clock,
            PlatformTransactionManager transactions, @Value("${casecircuit.notification.delivery.batch-size:50}") int batchSize) {
        if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("Notification batch size must be 1–100.");
        this.mapper = mapper;
        this.tenants = tenants;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setTimeout(10);
        this.batchSize = batchSize;
    }

    public int runOnce() {
        var now = Input.utcNow(clock);
        var candidates = mapper.due(now, batchSize);
        if (!candidates.isEmpty()) {
            long oldest = Duration.between(candidates.getFirst().availableAt(), now).toSeconds();
            if (oldest >= 300) LOG.warn("Notification outbox backlog oldestSeconds={} batchSize={}", oldest, candidates.size());
        }
        for (var candidate : candidates) {
            try {
                tx.executeWithoutResult(transaction -> process(candidate));
            } catch (RuntimeException failure) {
                String code = failure instanceof InvalidEvent ? "INVALID_EVENT" : "DELIVERY_FAILED";
                try {
                    tx.executeWithoutResult(transaction -> recordFailure(candidate, code));
                } catch (RuntimeException recoveryFailure) {
                    LOG.warn("Notification retry could not be stored eventId={} errorType={}", candidate.id(),
                            recoveryFailure.getClass().getSimpleName());
                }
            }
        }
        return candidates.size();
    }

    private void process(Candidate candidate) {
        var event = lockPending(candidate);
        if (event == null) return;
        var targets = snapshot(event);
        if (!targets.isEmpty()) {
            for (var recipient : mapper.eligible(candidate.tenantId(), event.id(), targets)) {
                mapper.deliver(candidate.tenantId(), event.id(), recipient, UUID.randomUUID(), event.eventType(), event.createdAt());
            }
        }
        if (mapper.processed(candidate.tenantId(), event.id(), event.attemptCount(), Input.utcNow(clock)) != 1) {
            throw new IllegalStateException("Pending notification event changed while locked.");
        }
    }

    private void recordFailure(Candidate candidate, String code) {
        var event = lockPending(candidate);
        if (event == null) return;
        int attempts = event.attemptCount() + 1;
        boolean terminal = attempts >= MAX_ATTEMPTS;
        long delay = Math.min(300, 5L << Math.min(6, event.attemptCount()));
        var next = Input.utcNow(clock).plusSeconds(delay);
        if (mapper.failed(candidate.tenantId(), event.id(), event.attemptCount(), next, code, terminal) == 1) {
            LOG.warn("Notification delivery failed eventId={} attempt={} terminal={} cause={}", event.id(), attempts, terminal, code);
        }
    }

    private Event lockPending(Candidate candidate) {
        // Ticket producers use account → tenant → ticket → outbox. Holding the tenant serializes all ticket changes.
        var tenant = tenants.lockTenant(candidate.tenantId());
        if (tenant == null || !tenant.status().equals("ACTIVE")) return null;
        var event = mapper.lockEvent(candidate.tenantId(), candidate.id());
        return due(candidate, event, Input.utcNow(clock)) ? event : null;
    }

    private static boolean due(Candidate candidate, Event event, LocalDateTime now) {
        return event != null && event.status().equals("PENDING") && event.attemptCount() == candidate.attemptCount()
                && !event.availableAt().isAfter(now);
    }

    private List<UUID> snapshot(Event event) {
        try {
            if (event.schemaVersion() != 1) throw new InvalidEvent();
            NotificationType.valueOf(event.eventType());
            var ids = json.readTree(event.payload()).path("recipientMembershipIds");
            if (!ids.isArray() || ids.size() > MAX_LEGACY_RECIPIENTS) throw new InvalidEvent();
            var unique = new LinkedHashSet<UUID>();
            for (var id : ids) {
                if (!id.isTextual()) throw new InvalidEvent();
                unique.add(Input.uuid(id.asText()));
            }
            return List.copyOf(unique);
        } catch (RuntimeException failure) {
            throw new InvalidEvent();
        }
    }

    private static final class InvalidEvent extends RuntimeException { }
}
