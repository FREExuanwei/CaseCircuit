package com.casecircuit.attachment.application;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;

import com.casecircuit.attachment.infrastructure.AttachmentScanRunner;
import com.casecircuit.attachment.infrastructure.AttachmentStorage;
import com.casecircuit.attachment.persistence.AttachmentMapper;
import com.casecircuit.attachment.persistence.AttachmentMapper.Due;
import com.casecircuit.attachment.persistence.AttachmentMapper.Entry;
import com.casecircuit.audit.application.AuditTrail;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.tenant.persistence.TenantMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.casecircuit.attachment.application.AttachmentLifecycle.State.*;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class AttachmentMaintenance {
    private static final Logger LOG = LoggerFactory.getLogger(AttachmentMaintenance.class);
    private static final int BATCH = 25;

    private final AttachmentMapper mapper;
    private final AttachmentStorage storage;
    private final AttachmentScanRunner scanner;
    private final AttachmentAvailability availability;
    private final AuditTrail audit;
    private final TenantMapper tenants;
    private final Clock clock;
    private final TransactionTemplate transactions;

    AttachmentMaintenance(AttachmentMapper mapper, AttachmentStorage storage, AttachmentScanRunner scanner,
                          AttachmentAvailability availability, AuditTrail audit, TenantMapper tenants, Clock clock,
                          PlatformTransactionManager manager) {
        this.mapper = mapper;
        this.storage = storage;
        this.scanner = scanner;
        this.availability = availability;
        this.audit = audit;
        this.tenants = tenants;
        this.clock = clock;
        this.transactions = new TransactionTemplate(manager);
    }

    public void runOnce() {
        if (!availability.enabled()) return;
        try {
            var now = Input.utcNow(clock);
            for (var candidate : mapper.dueForScan(now, BATCH)) {
                try { scan(candidate); } catch (RuntimeException failure) {
                    LOG.warn("Attachment scan step failed attachmentId={}", candidate.id());
                }
            }
            for (var candidate : mapper.dueForCleanup(now, BATCH)) {
                try { clean(candidate); } catch (RuntimeException failure) {
                    LOG.warn("Attachment cleanup step failed attachmentId={}", candidate.id());
                }
            }
            reconcile();
        } catch (RuntimeException unavailable) {
            LOG.warn("Attachment maintenance temporarily unavailable");
        }
    }

    private void scan(Due candidate) {
        var claimed = transactions.execute(status -> claim(candidate));
        if (claimed == null) return;
        var decision = scannerResult(claimed);
        transactions.executeWithoutResult(status -> {
            if (tenants.lockTenant(candidate.tenantId()) == null) return;
            var now = Input.utcNow(clock);
            var next = switch (decision) {
                case AVAILABLE, REJECTED -> AttachmentLifecycle.change(claimed, decision, null, now,
                        decision == REJECTED ? now : null, claimed.scanAttempts());
                case SCAN_UNAVAILABLE -> AttachmentLifecycle.change(claimed, decision, now.plusMinutes(5), null,
                        null, claimed.scanAttempts());
                case EXPIRED -> AttachmentLifecycle.change(claimed, decision, null, null, now, claimed.scanAttempts());
                default -> throw new IllegalStateException("Invalid attachment scan decision");
            };
            if (mapper.change(candidate.tenantId(), next, claimed.version()) == 1) record(candidate, decision.name());
        });
    }

    private Entry claim(Due candidate) {
        if (tenants.lockTenant(candidate.tenantId()) == null) return null;
        var row = current(candidate);
        var now = Input.utcNow(clock);
        if (row == null || row.scanDueAt() == null || row.scanDueAt().isAfter(now)) return null;
        var state = AttachmentLifecycle.State.valueOf(row.status());
        if (state == RESERVED || !now.isBefore(row.createdAt().plusHours(1))) {
            var expired = AttachmentLifecycle.change(row, EXPIRED, null, null, now, row.scanAttempts());
            if (mapper.change(candidate.tenantId(), expired, row.version()) == 1) record(candidate, EXPIRED.name());
            return null;
        }
        if (state != QUARANTINED && state != SCAN_UNAVAILABLE) return null;
        var leased = AttachmentLifecycle.change(row, state, now.plusMinutes(2), row.scannedAt(), null, row.scanAttempts() + 1);
        return mapper.change(candidate.tenantId(), leased, row.version()) == 1 ? leased : null;
    }

    private AttachmentLifecycle.State scannerResult(Entry row) {
        try (var content = storage.verified(row.storageKey(), row.byteSize(), row.contentSha256())) {
            return switch (scanner.scan(content, row.byteSize())) {
                case CLEAN -> {
                    storage.checkUnchanged(row.storageKey(), row.byteSize(), row.contentSha256());
                    yield AVAILABLE;
                }
                case REJECTED -> REJECTED;
                case UNAVAILABLE -> SCAN_UNAVAILABLE;
            };
        } catch (ApiFailure busy) {
            return SCAN_UNAVAILABLE;
        } catch (IOException missingOrChanged) {
            return EXPIRED;
        }
    }

    private void clean(Due candidate) {
        var row = current(candidate);
        if (row == null || row.cleanupDueAt() == null || row.cleanupDueAt().isAfter(Input.utcNow(clock))) return;
        var state = AttachmentLifecycle.State.valueOf(row.status());
        if (state != REJECTED && state != EXPIRED && state != REMOVED) return;
        java.time.LocalDateTime retryAt = null;
        try {
            storage.delete(row.storageKey());
        } catch (IOException unavailable) {
            retryAt = Input.utcNow(clock).plusMinutes(5);
            LOG.warn("Attachment bytes could not be cleaned attachmentId={}", row.id());
        }
        var cleaned = AttachmentLifecycle.change(row, state, null, row.scannedAt(), retryAt, row.scanAttempts());
        mapper.change(candidate.tenantId(), cleaned, row.version());
    }

    private void reconcile() {
        try {
            for (var file : storage.staleFiles(clock.instant().minus(Duration.ofHours(1)), 64)) {
                String status = mapper.storageStatus(file.key());
                if (status == null || !file.extension().equals("bin") && !RESERVED.name().equals(status)) {
                    storage.delete(file);
                }
            }
        } catch (IOException unavailable) {
            LOG.warn("Attachment orphan reconciliation temporarily unavailable");
        }
    }

    private Entry current(Due candidate) {
        var row = mapper.scoped(candidate.tenantId(), candidate.ticketId(), candidate.id());
        return row != null && row.version() == candidate.version() ? row : null;
    }

    private void record(Due candidate, String action) {
        audit.recordSystem(candidate.tenantId(), "ATTACHMENT_" + action, "TICKET_ATTACHMENT", candidate.id(), candidate.id());
    }
}
