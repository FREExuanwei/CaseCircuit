package com.casecircuit.attachment.application;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.casecircuit.attachment.infrastructure.AttachmentFormat;
import com.casecircuit.attachment.infrastructure.AttachmentStorage;
import com.casecircuit.attachment.persistence.AttachmentMapper;
import com.casecircuit.attachment.persistence.AttachmentMapper.Entry;
import com.casecircuit.audit.application.AuditTrail;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.tenant.persistence.TenantMapper;
import com.casecircuit.ticket.application.AttachmentGate;
import com.casecircuit.ticket.application.AttachmentGate.Scope;
import com.casecircuit.ticket.domain.TicketWorkflow.Visibility;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import static com.casecircuit.attachment.application.AttachmentLifecycle.State.*;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class AttachmentService {
    public record View(UUID id, String displayName, String contentType, long byteSize, String visibility, String status,
                       Instant createdAt, Instant scannedAt, boolean canRemove) {}
    public record Download(String displayName, String contentType, long byteSize, InputStream content) {}
    private record Reservation(Scope scope, Entry entry, AttachmentFormat.Request format) {}

    private final AttachmentGate gate;
    private final AttachmentAvailability availability;
    private final AttachmentMapper mapper;
    private final AttachmentStorage storage;
    private final AuditTrail audit;
    private final TenantMapper tenants;
    private final Clock clock;
    private final TransactionTemplate transactions;

    AttachmentService(AttachmentGate gate, AttachmentAvailability availability, AttachmentMapper mapper,
                      AttachmentStorage storage, AuditTrail audit, TenantMapper tenants,
                      Clock clock, PlatformTransactionManager manager) {
        this.gate = gate;
        this.availability = availability;
        this.mapper = mapper;
        this.storage = storage;
        this.audit = audit;
        this.tenants = tenants;
        this.clock = clock;
        this.transactions = new TransactionTemplate(manager);
    }

    public View upload(UUID ticketId, Visibility visibility, MultipartFile file) {
        availability.require();
        var reservation = transactions.execute(status -> reserve(ticketId, visibility, file));
        var row = reservation.entry();
        try (var content = file.getInputStream()) {
            var bytes = storage.store(row.storageKey(), reservation.format(), content, row.byteSize());
            return transactions.execute(status -> finish(reservation, visibility, bytes));
        } catch (IOException failure) {
            failReservation(reservation, EXPIRED);
            throw storageUnavailable();
        } catch (ApiFailure failure) {
            failReservation(reservation, failure.status() == HttpStatus.UNSUPPORTED_MEDIA_TYPE ? REJECTED : EXPIRED);
            throw failure;
        } catch (RuntimeException failure) {
            failReservation(reservation, EXPIRED);
            throw failure;
        }
    }

    public List<View> list(UUID ticketId, CursorPage.Request page) {
        availability.require();
        var scope = gate.read(ticketId);
        LocalDateTime afterAt = null;
        UUID afterId = null;
        if (page.after() != null) {
            var position = page.after().split("/", 2);
            afterAt = LocalDateTime.ofInstant(Instant.parse(position[0]), ZoneOffset.UTC);
            afterId = UUID.fromString(position[1]);
        }
        return mapper.list(scope.tenantId(), ticketId, scope.membershipId(), scope.readInternal(), scope.manages(),
                afterAt, afterId, page.size()).stream().map(row -> view(scope, row)).toList();
    }

    public View detail(UUID ticketId, UUID id) {
        availability.require();
        var scope = gate.read(ticketId);
        return view(scope, visible(scope, id));
    }

    public Download download(UUID ticketId, UUID id) {
        availability.require();
        var scope = gate.read(ticketId);
        var row = visible(scope, id);
        if (!row.status().equals(AVAILABLE.name())) {
            throw ApiFailure.conflict("ATTACHMENT_NOT_READY", "This attachment is not available for download.");
        }
        InputStream stream;
        try {
            stream = storage.verified(row.storageKey(), row.byteSize(), row.contentSha256());
        } catch (IOException missing) {
            transactions.executeWithoutResult(status -> {
                if (tenants.lockTenant(scope.tenantId()) == null) return;
                var now = Input.utcNow(clock);
                var expired = AttachmentLifecycle.change(row, EXPIRED, null, row.scannedAt(), now, row.scanAttempts());
                if (mapper.change(scope.tenantId(), expired, row.version()) == 1) recordSystem(scope, row, "CONTENT_MISSING");
            });
            throw storageUnavailable();
        }
        try {
            record(scope, row, "DOWNLOADED");
            return new Download(row.displayName(), row.contentType(), row.byteSize(), stream);
        } catch (RuntimeException failure) {
            try { stream.close(); } catch (IOException closing) { failure.addSuppressed(closing); }
            throw failure;
        }
    }

    public void remove(UUID ticketId, UUID id) {
        availability.require();
        transactions.executeWithoutResult(status -> {
            var snapshot = visible(gate.read(ticketId), id);
            var scope = gate.write(ticketId, Visibility.valueOf(snapshot.visibility()));
            var row = visible(scope, id);
            if (!canRemove(scope, row)) throw ApiFailure.denied();
            var removed = AttachmentLifecycle.change(row, REMOVED, null, row.scannedAt(), Input.utcNow(clock), row.scanAttempts());
            if (mapper.change(scope.tenantId(), removed, row.version()) != 1) {
                throw ApiFailure.conflict("ATTACHMENT_STATE_CONFLICT", "Refresh the attachment before retrying.");
            }
            record(scope, row, "REMOVED");
        });
    }

    private Reservation reserve(UUID ticketId, Visibility visibility, MultipartFile file) {
        var scope = gate.write(ticketId, visibility);
        var format = AttachmentFormat.request(file.getOriginalFilename(), file.getContentType(), file.getSize());
        if (mapper.quotaCount(scope.tenantId(), ticketId) >= 10) {
            throw ApiFailure.conflict("ATTACHMENT_LIMIT", "A ticket can have up to 10 available or processing attachments.");
        }
        var now = Input.utcNow(clock);
        var row = new Entry(UUID.randomUUID(), ticketId, scope.membershipId(), UUID.randomUUID().toString(),
                format.displayName(), format.contentType(), file.getSize(), null, visibility.name(), RESERVED.name(),
                now, now.plusMinutes(15), null, null, 0, 1);
        mapper.insert(scope.tenantId(), row);
        record(scope, row, "RESERVED");
        return new Reservation(scope, row, format);
    }

    private View finish(Reservation reservation, Visibility visibility, AttachmentStorage.Stored bytes) {
        var row = reservation.entry();
        var scope = gate.write(row.ticketId(), visibility);
        var quarantined = AttachmentLifecycle.change(row, QUARANTINED, bytes.size(), bytes.digest(), Input.utcNow(clock),
                null, null, 0);
        if (mapper.change(scope.tenantId(), quarantined, row.version()) != 1) {
            throw ApiFailure.conflict("ATTACHMENT_STATE_CONFLICT", "The attachment reservation has expired.");
        }
        record(scope, row, "QUARANTINED");
        return view(scope, quarantined);
    }

    private void failReservation(Reservation reservation, AttachmentLifecycle.State state) {
        try {
            transactions.executeWithoutResult(status -> {
                var row = reservation.entry();
                var scope = reservation.scope();
                if (tenants.lockTenant(scope.tenantId()) == null) return;
                var failed = AttachmentLifecycle.change(row, state, null, null, Input.utcNow(clock), 0);
                if (mapper.change(scope.tenantId(), failed, row.version()) == 1) recordSystem(scope, row, state.name());
            });
        } catch (RuntimeException unavailable) {
            // The committed reservation remains eligible for timed cleanup if compensation cannot commit now.
        }
    }

    private Entry visible(Scope scope, UUID id) {
        var row = mapper.visible(scope.tenantId(), scope.ticketId(), id, scope.membershipId(), scope.readInternal(), scope.manages());
        if (row == null) throw ApiFailure.missing();
        return row;
    }

    private void record(Scope scope, Entry row, String action) {
        audit.record(scope.tenantId(), scope.userId(), scope.membershipId(), "ATTACHMENT_" + action,
                "TICKET_ATTACHMENT", row.id(), null);
    }

    private void recordSystem(Scope scope, Entry row, String action) {
        audit.recordSystem(scope.tenantId(), "ATTACHMENT_" + action, "TICKET_ATTACHMENT", row.id(), row.id());
    }

    private static View view(Scope scope, Entry row) {
        return new View(row.id(), row.displayName(), row.contentType(), row.byteSize(), row.visibility(), row.status(),
                row.createdAt().toInstant(ZoneOffset.UTC), row.scannedAt() == null ? null : row.scannedAt().toInstant(ZoneOffset.UTC),
                canRemove(scope, row));
    }

    private static boolean canRemove(Scope scope, Entry row) {
        boolean writable = row.visibility().equals(Visibility.INTERNAL.name()) ? scope.canWriteInternal() : scope.canWritePublic();
        return writable && (scope.manages() || row.uploadedBy().equals(scope.membershipId()));
    }

    private static ApiFailure storageUnavailable() {
        return new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "ATTACHMENT_STORAGE_UNAVAILABLE", "Attachment storage is unavailable.");
    }
}
