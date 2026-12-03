package com.casecircuit.ticket.application;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.casecircuit.ticket.domain.TicketWorkflow.Action;
import com.casecircuit.ticket.persistence.TicketMapper;

public final class TicketViews {
    private TicketViews() {}

    public record Ticket(UUID id, String number, String title, String description, UUID categoryId,
                         String priority, String status, String waitingReason, UUID requesterMembershipId,
                         UUID assigneeMembershipId, long version, int cycleNo, Instant createdAt, Instant updatedAt,
                         Instant firstSubmittedAt, Instant lastResolvedAt, Instant archivedAt,
                         String requesterDisplayName, String assigneeDisplayName, String categoryName,
                         String slaRisk, Instant slaDueAt, Instant slaAsOf) {}
    public record Actions(List<Action> allowedActions, boolean assignable, long version,
                          boolean canCommentPublic, boolean canCommentInternal, boolean canEditDraft, boolean canTriage,
                          String requesterDisplayName, String assigneeDisplayName, String categoryName,
                          boolean canUploadPublic, boolean canUploadInternal) {}
    public record Assignment(UUID id, UUID assigneeMembershipId, UUID actorMembershipId, Instant startedAt,
                             Instant endedAt, String reason, String assigneeDisplayName, String actorDisplayName) {}
    public record Assigned(Assignment assignment, long ticketVersion) {}
    public record History(UUID id, String kind, String action, UUID actorMembershipId, String fromStatus,
                          String toStatus, String reason, Instant occurredAt, Integer cycleNo, long ticketVersion,
                          UUID oldCategoryId, UUID newCategoryId, String oldPriority, String newPriority,
                          String actorDisplayName) {}
    public record Comment(UUID id, UUID authorMembershipId, String authorDisplayName,
                          String visibility, String body, Instant createdAt) {}
    public record Category(UUID id, String code, String name, boolean active) {}
    public record Assignee(UUID membershipId, String displayName) {}
    public record Summary(Long mineOpen, Long mineSubmitted, Long assignedOpen, Long queueOpen,
                          Long mineAtRisk, Long mineBreached, Long assignedAtRisk, Long assignedBreached,
                          Long queueAtRisk, Long queueBreached) {}

    static Ticket ticket(TicketMapper.Ticket row, boolean labels) {
        return ticket(row, labels, null);
    }

    static Ticket ticket(TicketMapper.Ticket row, boolean labels, LocalDateTime slaAsOf) {
        return new Ticket(row.id(), row.number() == null ? null : String.format(Locale.ROOT, "CC-%06d", row.number()),
                row.title(), row.description(), row.categoryId(), row.priority(), row.status(), row.waitingReason(),
                row.requesterMembershipId(), row.assigneeMembershipId(), row.version(), row.cycleNo(),
                utc(row.createdAt()), utc(row.updatedAt()), utc(row.firstSubmittedAt()), utc(row.lastResolvedAt()),
                utc(row.archivedAt()), labels ? row.requesterDisplayName() : null, labels ? row.assigneeDisplayName() : null,
                labels ? row.categoryName() : null, labels ? row.slaRisk() : null,
                labels ? utc(row.slaDueAt()) : null, utc(slaAsOf));
    }

    static Assignment assignment(TicketMapper.Assignment row) {
        return new Assignment(row.id(), row.assigneeMembershipId(), row.actorMembershipId(), utc(row.startedAt()),
                utc(row.endedAt()), row.reason(), row.assigneeDisplayName(), row.actorDisplayName());
    }

    static History history(TicketMapper.History row) {
        return new History(row.id(), row.kind(), row.action(), row.actorMembershipId(), row.fromState(), row.toState(),
                row.reason(), utc(row.occurredAt()), row.cycleNo(), row.ticketVersion(), row.oldCategoryId(),
                row.newCategoryId(), row.oldPriority(), row.newPriority(), row.actorDisplayName());
    }

    static Comment comment(TicketMapper.Comment row) {
        return new Comment(row.id(), row.authorMembershipId(), row.authorDisplayName(), row.visibility(), row.body(),
                utc(row.createdAt()));
    }

    static Category category(TicketMapper.Category row) { return new Category(row.id(), row.code(), row.name(), row.active()); }

    static Instant utc(LocalDateTime time) { return time == null ? null : time.toInstant(ZoneOffset.UTC); }
}
