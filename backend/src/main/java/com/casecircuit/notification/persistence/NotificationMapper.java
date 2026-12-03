package com.casecircuit.notification.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface NotificationMapper {
    record Outbox(UUID id, UUID tenantId, UUID ticketId, String eventKey, String eventType, String visibility, String payload,
                  LocalDateTime availableAt, LocalDateTime createdAt) {}
    record Candidate(UUID tenantId, UUID id, int attemptCount, LocalDateTime availableAt) {}
    record Event(UUID id, UUID ticketId, String eventType, int schemaVersion, String payload, String status,
                 int attemptCount, LocalDateTime availableAt, LocalDateTime createdAt) {}
    record Row(UUID id, UUID ticketId, String type, LocalDateTime createdAt, LocalDateTime readAt) {}
    record Stamp(long total, long unread, LocalDateTime newestAt) {}

    void enqueue(Outbox event);
    List<UUID> dispatchers(UUID tenantId, boolean internal);
    List<Candidate> due(LocalDateTime now, int size);
    Event lockEvent(UUID tenantId, UUID eventId);
    List<UUID> eligible(UUID tenantId, UUID eventId, List<UUID> snapshot);
    int deliver(UUID tenantId, UUID eventId, UUID recipient, UUID id, String type, LocalDateTime createdAt);
    int processed(UUID tenantId, UUID eventId, int expectedAttempts, LocalDateTime now);
    int failed(UUID tenantId, UUID eventId, int expectedAttempts, LocalDateTime next, String code, boolean terminal);

    List<Row> list(UUID tenantId, UUID memberId, Boolean unread, String type, LocalDateTime afterAt, UUID afterId, int size);
    Row find(UUID tenantId, UUID memberId, UUID id);
    long unreadCount(UUID tenantId, UUID memberId);
    Stamp stamp(UUID tenantId, UUID memberId);
    int read(UUID tenantId, UUID memberId, UUID id, LocalDateTime now);
}
