package com.casecircuit.ticket.application;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

import com.casecircuit.common.infrastructure.CommandReceipts;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.notification.application.NotificationEvents;
import com.casecircuit.sla.application.TicketSla;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.tenant.application.TenantContext.Scope;
import com.casecircuit.ticket.domain.TicketWorkflow;
import com.casecircuit.ticket.domain.TicketWorkflow.Action;
import com.casecircuit.ticket.domain.TicketWorkflow.Priority;
import com.casecircuit.ticket.domain.TicketWorkflow.Status;
import com.casecircuit.ticket.domain.TicketWorkflow.Visibility;
import com.casecircuit.ticket.domain.TicketWorkflow.WaitingReason;
import com.casecircuit.ticket.persistence.TicketMapper;
import com.casecircuit.ticket.persistence.TicketMapper.Ticket;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.casecircuit.ticket.application.TicketAccess.require;
import static com.casecircuit.ticket.application.TicketValidation.required;
import static com.casecircuit.ticket.application.TicketValidation.text;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class TicketCommands {
    public record Draft(String title, String description, UUID categoryId, Priority priority) {}
    private record Transition(long version, Action action, String reason, String waitingReason) {}
    private record Assignment(long version, UUID assignee, String reason) {}
    private record Comment(String body, Visibility visibility) {}

    private final TicketMapper tickets;
    private final TenantContext context;
    private final TicketWriteContext writes;
    private final CommandReceipts receipts;
    private final Clock clock;
    private final TicketSla sla;
    private final NotificationEvents notifications;

    TicketCommands(TicketMapper tickets, TenantContext context, TicketWriteContext writes, CommandReceipts receipts,
                   Clock clock, TicketSla sla, NotificationEvents notifications) {
        this.tickets = tickets;
        this.context = context;
        this.writes = writes;
        this.receipts = receipts;
        this.clock = clock;
        this.sla = sla;
        this.notifications = notifications;
    }

    @Transactional
    public TicketViews.Ticket create(Draft body, String key) {
        var scope = writes.lock();
        scope.access().require("ticket.create");
        var input = normalized(body);
        var draft = new Draft(orEmpty(input.title()), orEmpty(input.description()), input.categoryId(),
                input.priority() == null ? Priority.P3 : input.priority());
        return receipts.apply(scope.principal().id(), scope.tenantId(), "ticket.create", key, draft, TicketViews.Ticket.class, () -> {
            if (draft.categoryId() != null) requireActiveCategory(scope.tenantId(), draft.categoryId());
            var now = Input.utcNow(clock);
            var ticket = new Ticket(UUID.randomUUID(), null, scope.access().membershipId(), null, draft.categoryId(),
                    draft.title(), draft.description(), draft.priority().name(), Status.DRAFT.name(), 1, 0, null,
                    now, now, null, null, null, null, null, null, null, null, null);
            tickets.insertDraft(scope.tenantId(), ticket);
            writes.audit(scope, "TICKET_DRAFT_CREATED", "TICKET", ticket.id());
            return TicketViews.ticket(ticket, false);
        });
    }

    @Transactional
    public TicketViews.Ticket editDraft(UUID id, long version, Draft body, boolean categorySpecified) {
        var scope = writes.lock();
        var access = locked(scope, id);
        var ticket = access.ticket();
        require(access.editsDraft());
        checkVersion(ticket, version);
        if (access.status() != Status.DRAFT || ticket.archivedAt() != null) throw stateConflict();

        var draft = normalized(body);
        var title = draft.title() == null ? ticket.title() : draft.title();
        var description = draft.description() == null ? ticket.description() : draft.description();
        var priority = draft.priority() == null ? ticket.priority() : draft.priority().name();
        var category = categorySpecified ? draft.categoryId() : ticket.categoryId();
        if (categorySpecified && category != null) requireActiveCategory(scope.tenantId(), category);
        if (Objects.equals(category, ticket.categoryId()) && priority.equals(ticket.priority())
                && title.equals(ticket.title()) && description.equals(ticket.description())) return TicketViews.ticket(ticket, false);

        var updated = new Ticket(id, null, ticket.requesterMembershipId(), null, category, title, description, priority,
                ticket.status(), version + 1, ticket.cycleNo(), null, ticket.createdAt(), changeTime(ticket),
                ticket.firstSubmittedAt(), ticket.lastResolvedAt(), ticket.archivedAt(), null, null, null, null, null, null);
        checkUpdated(tickets.updateDraft(scope.tenantId(), updated, version));
        writes.audit(scope, "TICKET_DRAFT_EDITED", "TICKET", id);
        return TicketViews.ticket(updated, false);
    }

    @Transactional
    public TicketViews.Ticket triage(UUID id, long version, Priority priority, UUID category, String reason) {
        var scope = writes.lock();
        var access = locked(scope, id);
        var ticket = access.ticket();
        require(access.triages());
        checkVersion(ticket, version);
        if (!access.triageOpen() || (priority != null && access.status() != Status.SUBMITTED)) throw stateConflict();
        if (priority == null && category == null) throw ApiFailure.invalid("Provide a priority or category to update.");
        var message = required(text(reason, 500, "reason", true), "a triage reason");
        var newCategory = category == null ? ticket.categoryId() : category;
        var newPriority = priority == null ? ticket.priority() : priority.name();
        if (category != null) requireActiveCategory(scope.tenantId(), category);
        if (Objects.equals(newCategory, ticket.categoryId()) && newPriority.equals(ticket.priority())) {
            return TicketViews.ticket(ticket, false);
        }

        var now = changeTime(ticket);
        var updated = new Ticket(id, ticket.number(), ticket.requesterMembershipId(), ticket.assigneeMembershipId(),
                newCategory, ticket.title(), ticket.description(), newPriority, ticket.status(), version + 1, ticket.cycleNo(),
                ticket.waitingReason(), ticket.createdAt(), now, ticket.firstSubmittedAt(), ticket.lastResolvedAt(),
                ticket.archivedAt(), null, null, null, null, null, null);
        checkUpdated(tickets.updateTriage(scope.tenantId(), updated, version));
        if (!newPriority.equals(ticket.priority())) {
            sla.onPriorityChange(scope.tenantId(), ticket, updated, scope.access().membershipId());
        }
        tickets.insertTriageHistory(scope.tenantId(), id, new TicketMapper.History(UUID.randomUUID(), "TRIAGE",
                scope.access().membershipId(), "TRIAGE", null, null, updated.version(), updated.cycleNo(), message,
                ticket.categoryId(), newCategory, ticket.priority(), newPriority, now, null));
        writes.audit(scope, "TICKET_TRIAGED", "TICKET", id);
        return TicketViews.ticket(updated, false);
    }

    @Transactional
    public TicketViews.Ticket transition(UUID id, long version, Action action, String reason, String waitingReason, String key) {
        var scope = writes.lock();
        var access = visible(scope, id);
        require(access.transitionActor(action));
        var input = new Transition(version, action, optionalReason(reason), waitingReason);
        return receipts.apply(scope.principal().id(), scope.tenantId(), "ticket.transition:" + id, key, input,
                TicketViews.Ticket.class, () -> applyTransition(scope, id, input));
    }

    private TicketViews.Ticket applyTransition(Scope scope, UUID id, Transition input) {
        var access = locked(scope, id);
        var ticket = access.ticket();
        var action = input.action();
        require(access.transitionActor(action));
        checkVersion(ticket, input.version());
        if (action == Action.ASSIGN || !access.transitionAllowed(action, Input.utcNow(clock))) throw stateConflict();
        String waitingReason = null;
        if (action == Action.WAIT) {
            waitingReason = required(input.waitingReason(), "a waiting reason");
            TicketValidation.option(WaitingReason.class, waitingReason, "waiting reason");
        } else if (input.waitingReason() != null) {
            throw ApiFailure.invalid("This action does not accept a waiting reason.");
        }
        if (action == Action.RESOLVE || action == Action.CANCEL || action == Action.WAIT || action == Action.REOPEN) {
            required(input.reason(), "a reason");
        }

        var now = changeTime(ticket);
        Long number = ticket.number();
        if (action == Action.SUBMIT) {
            required(ticket.title(), "a title before submitting");
            required(ticket.description(), "a description before submitting");
            if (ticket.categoryId() == null) throw ApiFailure.invalid("Select an active category before submitting.");
            requireActiveCategory(scope.tenantId(), ticket.categoryId());
            if (tickets.advanceCounter(scope.tenantId()) != 1) throw new IllegalStateException("Ticket counter is missing.");
            number = tickets.currentNumber(scope.tenantId());
        }
        var status = TicketWorkflow.next(access.status(), action);
        var assignee = ticket.assigneeMembershipId();
        int cycle = ticket.cycleNo();
        if (action == Action.REOPEN) {
            if (assignee != null && tickets.closeAssignment(scope.tenantId(), id, now) != 1) {
                throw new IllegalStateException("Current assignment interval is missing.");
            }
            assignee = null;
            cycle = Math.incrementExact(cycle);
        } else if (action == Action.SUBMIT) {
            cycle = 1;
        }
        var updated = new Ticket(id, number, ticket.requesterMembershipId(), assignee,
                ticket.categoryId(), ticket.title(), ticket.description(), ticket.priority(), status.name(), ticket.version() + 1,
                cycle, waitingReason, ticket.createdAt(), now,
                action == Action.SUBMIT ? now : ticket.firstSubmittedAt(), action == Action.RESOLVE ? now : ticket.lastResolvedAt(),
                ticket.archivedAt(), null, null, null, null, null, null);
        checkUpdated(tickets.updateTransition(scope.tenantId(), updated, input.version()));
        sla.onTransition(scope.tenantId(), ticket, updated, action, scope.access().membershipId());
        notifications.transition(scope.tenantId(), updated, action, scope.access().membershipId());
        recordStatus(scope, ticket, updated, action.name(), input.reason(), Visibility.PUBLIC);
        return TicketViews.ticket(updated, false);
    }

    @Transactional
    public TicketViews.Assigned assign(UUID id, long version, UUID assigneeId, String reason, String key) {
        if (assigneeId == null) throw ApiFailure.invalid("Select an assignee.");
        require(visible(context.current(), id).assigns());
        var locked = writes.lockAssignment(assigneeId);
        var scope = locked.scope();
        require(visible(scope, id).assigns());
        var input = new Assignment(version, assigneeId, optionalReason(reason));
        return receipts.apply(scope.principal().id(), scope.tenantId(), "ticket.assign:" + id, key, input,
                TicketViews.Assigned.class, () -> applyAssignment(scope, id, input, locked.activeCandidateAccount()));
    }

    private TicketViews.Assigned applyAssignment(Scope scope, UUID id, Assignment input, boolean activeCandidateAccount) {
        var access = locked(scope, id);
        var ticket = access.ticket();
        require(access.assigns());
        checkVersion(ticket, input.version());
        if (!access.assignmentOpen()) throw stateConflict();
        var candidate = activeCandidateAccount ? tickets.eligibleAssignee(scope.tenantId(), input.assignee()) : null;
        if (candidate == null || input.assignee().equals(ticket.requesterMembershipId())
                || input.assignee().equals(ticket.assigneeMembershipId())) {
            throw ApiFailure.conflict("ASSIGNEE_INVALID", "Select a different active Agent in this organization.");
        }
        boolean transfer = TicketWorkflow.activeAssignment(access.status());
        if (transfer) required(input.reason(), "a transfer reason");
        var now = changeTime(ticket);
        var status = transfer ? access.status() : TicketWorkflow.next(access.status(), Action.ASSIGN);
        var updated = new Ticket(id, ticket.number(), ticket.requesterMembershipId(), input.assignee(), ticket.categoryId(),
                ticket.title(), ticket.description(), ticket.priority(), status.name(), ticket.version() + 1, ticket.cycleNo(),
                ticket.waitingReason(), ticket.createdAt(), now, ticket.firstSubmittedAt(), ticket.lastResolvedAt(),
                ticket.archivedAt(), null, null, null, null, null, null);
        if (transfer && tickets.closeAssignment(scope.tenantId(), id, now) != 1) {
            throw new IllegalStateException("Current assignment interval is missing.");
        }
        var assignment = new TicketMapper.Assignment(UUID.randomUUID(), input.assignee(), scope.access().membershipId(),
                now, null, input.reason(), candidate.displayName(), writes.displayName(scope));
        checkUpdated(tickets.updateTransition(scope.tenantId(), updated, input.version()));
        tickets.insertAssignment(scope.tenantId(), id, assignment);
        sla.onAssignment(scope.tenantId(), updated, scope.access().membershipId());
        notifications.assignment(scope.tenantId(), updated, scope.access().membershipId(), transfer);
        recordStatus(scope, ticket, updated, transfer ? "TRANSFER" : Action.ASSIGN.name(), input.reason(), Visibility.INTERNAL);
        return new TicketViews.Assigned(TicketViews.assignment(assignment), updated.version());
    }

    @Transactional
    public TicketViews.Comment comment(UUID id, String body, Visibility visibility, String key) {
        var scope = writes.lock();
        var access = visible(scope, id);
        require(access.commentActor(visibility));
        var input = new Comment(required(text(body, 3000, "comment", true), "a comment"), visibility);
        return receipts.apply(scope.principal().id(), scope.tenantId(), "ticket.comment:" + id, key, input,
                TicketViews.Comment.class, () -> {
                    var checked = locked(scope, id);
                    require(checked.commentActor(visibility));
                    if (!checked.commentsOpen()) throw stateConflict();
                    var row = new TicketMapper.Comment(UUID.randomUUID(), scope.access().membershipId(),
                            writes.displayName(scope), input.body(), visibility.name(), Input.utcNow(clock));
                    tickets.insertComment(scope.tenantId(), id, row);
                    sla.onComment(scope.tenantId(), checked.ticket(), scope.access().membershipId(), visibility, row.createdAt());
                    notifications.comment(scope.tenantId(), checked.ticket(), row.id(), scope.access().membershipId(), visibility);
                    writes.audit(scope, "TICKET_COMMENT_ADDED", "TICKET", id);
                    return TicketViews.comment(row);
                });
    }

    private void recordStatus(Scope scope, Ticket before, Ticket after, String action, String reason, Visibility visibility) {
        tickets.insertStatusHistory(scope.tenantId(), after.id(), new TicketMapper.History(UUID.randomUUID(), "STATUS",
                scope.access().membershipId(), action, before.status(), after.status(), after.version(), after.cycleNo(),
                reason, null, null, null, null, after.updatedAt(), null), visibility.name());
        writes.audit(scope, "TICKET_" + action, "TICKET", after.id());
    }

    private TicketAccess visible(Scope scope, UUID id) { return TicketAccess.visible(scope, tickets.find(scope.tenantId(), id)); }

    private TicketAccess locked(Scope scope, UUID id) { return TicketAccess.visible(scope, tickets.lock(scope.tenantId(), id)); }

    private void requireActiveCategory(UUID tenantId, UUID categoryId) {
        var category = tickets.category(tenantId, categoryId);
        if (category == null || !category.active()) throw ApiFailure.invalid("Select an active category in this organization.");
    }

    private LocalDateTime changeTime(Ticket ticket) {
        var now = Input.utcNow(clock);
        return now.isAfter(ticket.updatedAt()) ? now : ticket.updatedAt().plusNanos(1_000);
    }

    private static Draft normalized(Draft input) {
        return new Draft(text(input.title(), 120, "title", false), text(input.description(), 5000, "description", true),
                input.categoryId(), input.priority());
    }

    private static String orEmpty(String value) { return value == null ? "" : value; }

    private static String optionalReason(String reason) {
        var text = text(reason, 500, "reason", true);
        return text == null || text.isEmpty() ? null : text;
    }

    private static void checkVersion(Ticket ticket, long version) {
        if (ticket.version() != version) throw versionMismatch();
    }

    private static void checkUpdated(int changed) {
        if (changed != 1) throw versionMismatch();
    }

    private static ApiFailure stateConflict() {
        return ApiFailure.conflict("TICKET_STATE_CONFLICT", "This action is unavailable for the current ticket state.");
    }

    private static ApiFailure versionMismatch() {
        return new ApiFailure(HttpStatus.PRECONDITION_FAILED, "VERSION_MISMATCH", "Refresh the ticket before retrying.");
    }
}
