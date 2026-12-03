package com.casecircuit.ticket.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TicketMapper {
    record Ticket(UUID id, Long number, UUID requesterMembershipId, UUID assigneeMembershipId, UUID categoryId,
                  String title, String description, String priority, String status, long version, int cycleNo,
                  String waitingReason, LocalDateTime createdAt, LocalDateTime updatedAt, LocalDateTime firstSubmittedAt,
                  LocalDateTime lastResolvedAt, LocalDateTime archivedAt, String requesterDisplayName,
                  String assigneeDisplayName, String categoryName, String slaRisk, LocalDateTime slaDueAt,
                  LocalDateTime slaSortAt) {}

    record Category(UUID id, String code, String name, boolean active, LocalDateTime createdAt, LocalDateTime updatedAt) {}
    record Assignee(UUID membershipId, String displayName) {}
    record Assignment(UUID id, UUID assigneeMembershipId, UUID actorMembershipId, LocalDateTime startedAt,
                      LocalDateTime endedAt, String reason, String assigneeDisplayName, String actorDisplayName) {}
    record Comment(UUID id, UUID authorMembershipId, String authorDisplayName, String body, String visibility,
                   LocalDateTime createdAt) {}
    record History(UUID id, String kind, UUID actorMembershipId, String action, String fromState, String toState,
                   long ticketVersion, Integer cycleNo, String reason, UUID oldCategoryId, UUID newCategoryId,
                   String oldPriority, String newPriority, LocalDateTime occurredAt, String actorDisplayName) {}
    record Query(UUID tenantId, UUID memberId, String scope, Long number, String status, String priority, UUID categoryId,
                 UUID assigneeId, Boolean archived, String keyword, LocalDateTime createdFrom, LocalDateTime createdTo,
                 String sort, LocalDateTime afterAt, UUID afterId, int size, boolean submittedOnly, Set<String> statuses,
                 String slaRisk, LocalDateTime slaAsOf) {}

    Ticket find(UUID tenantId, UUID id);
    Ticket lock(UUID tenantId, UUID id);
    List<Ticket> list(Query query);
    long count(Query query);
    void insertDraft(UUID tenantId, Ticket ticket);
    int updateDraft(UUID tenantId, Ticket ticket, long expectedVersion);
    int updateTransition(UUID tenantId, Ticket ticket, long expectedVersion);
    int updateTriage(UUID tenantId, Ticket ticket, long expectedVersion);
    int advanceCounter(UUID tenantId);
    long currentNumber(UUID tenantId);

    Category category(UUID tenantId, UUID id);
    Category lockCategory(UUID tenantId, UUID id);
    List<Category> categories(UUID tenantId, boolean includeInactive, UUID after, int size);
    void insertCategory(UUID tenantId, Category category);
    int updateCategory(UUID tenantId, Category category);

    Assignee eligibleAssignee(UUID tenantId, UUID id);
    List<Assignee> assignees(UUID tenantId, UUID after, int size);
    boolean hasActiveAssignments(UUID tenantId, UUID membershipId);
    boolean hasActiveAssignmentsForUser(UUID userId);
    List<Assignment> assignments(UUID tenantId, UUID ticketId, boolean internal, LocalDateTime afterAt,
                                 UUID afterId, int size);
    void insertAssignment(UUID tenantId, UUID ticketId, Assignment assignment);
    int closeAssignment(UUID tenantId, UUID ticketId, LocalDateTime now);

    List<History> history(UUID tenantId, UUID ticketId, boolean internal, LocalDateTime afterAt, UUID afterId, int size);
    void insertStatusHistory(UUID tenantId, UUID ticketId, History history, String reasonVisibility);
    void insertTriageHistory(UUID tenantId, UUID ticketId, History history);

    List<Comment> comments(UUID tenantId, UUID ticketId, boolean internal, LocalDateTime afterAt, UUID afterId, int size);
    void insertComment(UUID tenantId, UUID ticketId, Comment comment);
}
