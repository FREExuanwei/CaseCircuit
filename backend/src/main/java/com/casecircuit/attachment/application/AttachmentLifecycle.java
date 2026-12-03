package com.casecircuit.attachment.application;

import java.time.LocalDateTime;

import com.casecircuit.attachment.persistence.AttachmentMapper.Entry;

final class AttachmentLifecycle {
    enum State { RESERVED, QUARANTINED, AVAILABLE, REJECTED, SCAN_UNAVAILABLE, EXPIRED, REMOVED }

    private AttachmentLifecycle() {}

    static Entry change(Entry entry, State state, LocalDateTime scanDue, LocalDateTime scanned,
                        LocalDateTime cleanupDue, int attempts) {
        return change(entry, state, entry.byteSize(), entry.contentSha256(), scanDue, scanned, cleanupDue, attempts);
    }

    static Entry change(Entry entry, State state, long bytes, byte[] digest, LocalDateTime scanDue,
                        LocalDateTime scanned, LocalDateTime cleanupDue, int attempts) {
        return new Entry(entry.id(), entry.ticketId(), entry.uploadedBy(), entry.storageKey(), entry.displayName(),
                entry.contentType(), bytes, digest, entry.visibility(), state.name(), entry.createdAt(), scanDue, scanned,
                cleanupDue, attempts, entry.version() + 1);
    }
}
