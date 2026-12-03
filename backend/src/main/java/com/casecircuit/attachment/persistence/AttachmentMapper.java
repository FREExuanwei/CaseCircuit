package com.casecircuit.attachment.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AttachmentMapper {
    record Entry(UUID id, UUID ticketId, UUID uploadedBy, String storageKey, String displayName, String contentType,
                 long byteSize, byte[] contentSha256, String visibility, String status, LocalDateTime createdAt,
                 LocalDateTime scanDueAt, LocalDateTime scannedAt, LocalDateTime cleanupDueAt, int scanAttempts, long version) {}
    record Due(UUID tenantId, UUID ticketId, UUID id, long version) {}

    long quotaCount(UUID tenantId, UUID ticketId);
    void insert(UUID tenantId, Entry entry);
    Entry scoped(UUID tenantId, UUID ticketId, UUID id);
    Entry visible(UUID tenantId, UUID ticketId, UUID id, UUID membershipId, boolean readInternal, boolean manages);
    List<Entry> list(UUID tenantId, UUID ticketId, UUID membershipId, boolean readInternal, boolean manages,
                     LocalDateTime afterAt, UUID afterId, int size);

    int change(UUID tenantId, Entry entry, long expectedVersion);
    List<Due> dueForScan(LocalDateTime now, int size);
    List<Due> dueForCleanup(LocalDateTime now, int size);
    String storageStatus(String storageKey);
}
