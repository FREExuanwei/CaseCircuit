package com.casecircuit.sla.application;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.sla.persistence.SlaMapper;
import com.casecircuit.sla.persistence.SlaMapper.Candidate;
import com.casecircuit.sla.persistence.SlaMapper.Cycle;
import com.casecircuit.tenant.persistence.TenantMapper;
import com.casecircuit.ticket.persistence.TicketMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class SlaScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(SlaScheduler.class);

    private final SlaMapper mapper;
    private final TenantMapper tenants;
    private final TicketMapper tickets;
    private final TicketSla sla;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final int batchSize;

    SlaScheduler(SlaMapper mapper, TenantMapper tenants, TicketMapper tickets, TicketSla sla, Clock clock,
            PlatformTransactionManager transactions, @Value("${casecircuit.sla.scheduler.batch-size:100}") int batchSize) {
        if (batchSize < 1 || batchSize > 500) throw new IllegalArgumentException("SLA scheduler batch size must be 1–500.");
        this.mapper = mapper;
        this.tenants = tenants;
        this.tickets = tickets;
        this.sla = sla;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.batchSize = batchSize;
    }

    public int runOnce() {
        var now = Input.utcNow(clock);
        var candidates = mapper.due(now, batchSize);
        if (!candidates.isEmpty()) {
            long oldestSeconds = Duration.between(candidates.getFirst().nextCheckAt(), now).toSeconds();
            if (oldestSeconds >= 300) LOG.warn("SLA scheduler backlog oldestSeconds={} batchSize={}", oldestSeconds, candidates.size());
        }
        for (var candidate : candidates) {
            try {
                transaction.executeWithoutResult(status -> process(candidate));
            } catch (RuntimeException failure) {
                LOG.warn("SLA cycle check failed cycleId={} attempt={} errorType={}", candidate.cycleId(),
                        candidate.failureCount() + 1, failure.getClass().getSimpleName());
                try {
                    transaction.executeWithoutResult(status -> postpone(candidate));
                } catch (RuntimeException recoveryFailure) {
                    LOG.warn("SLA cycle retry could not be stored cycleId={} errorType={}", candidate.cycleId(),
                            recoveryFailure.getClass().getSimpleName());
                }
            }
        }
        return candidates.size();
    }

    private void process(Candidate candidate) {
        if (!lockTenant(candidate)) return;
        var ticket = tickets.lock(candidate.tenantId(), candidate.ticketId());
        if (ticket == null || ticket.archivedAt() != null) return;
        var row = mapper.lockCycleById(candidate.tenantId(), candidate.ticketId(), candidate.cycleId());
        var now = Input.utcNow(clock);
        if (due(row, now) && ticket.cycleNo() == row.cycleNo()) sla.settleScheduled(candidate.tenantId(), ticket, row, now);
    }

    private void postpone(Candidate candidate) {
        if (!lockTenant(candidate)) return;
        var ticket = tickets.lock(candidate.tenantId(), candidate.ticketId());
        if (ticket == null || ticket.archivedAt() != null) return;
        var row = mapper.lockCycleById(candidate.tenantId(), candidate.ticketId(), candidate.cycleId());
        var now = Input.utcNow(clock);
        if (due(row, now) && row.version() == candidate.version()) {
            long delay = Math.min(1800, 30L << Math.min(6, row.failureCount()));
            mapper.postpone(candidate.tenantId(), candidate.ticketId(), candidate.cycleId(), row.version(), now.plusSeconds(delay));
        }
    }

    private boolean lockTenant(Candidate candidate) {
        var tenant = tenants.lockTenant(candidate.tenantId());
        return tenant != null && tenant.status().equals("ACTIVE");
    }

    private static boolean due(Cycle row, LocalDateTime now) {
        return row != null && row.endedAt() == null && row.nextCheckAt() != null && !row.nextCheckAt().isAfter(now);
    }
}
