package com.casecircuit.ticket.application;

import java.time.LocalDateTime;

import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.tenant.application.TenantContext.Scope;
import com.casecircuit.ticket.domain.TicketWorkflow;
import com.casecircuit.ticket.domain.TicketWorkflow.Action;
import com.casecircuit.ticket.domain.TicketWorkflow.Status;
import com.casecircuit.ticket.domain.TicketWorkflow.Visibility;
import com.casecircuit.ticket.persistence.TicketMapper.Ticket;

record TicketAccess(Scope scope, Ticket ticket) {
    static TicketAccess visible(Scope scope, Ticket ticket) {
        if (ticket == null) throw ApiFailure.missing();
        var access = new TicketAccess(scope, ticket);
        access.requireVisible();
        return access;
    }

    boolean owns() { return scope.access().membershipId().equals(ticket.requesterMembershipId()); }

    boolean assigned() {
        return !owns() && scope.access().membershipId().equals(ticket.assigneeMembershipId())
                && scope.access().roleCodes().contains("AGENT");
    }

    boolean tenantWide() { return ticket.number() != null && has("ticket.read.tenant"); }

    private void requireVisible() {
        if (!(owns() && has("ticket.read.self") || assigned() && has("ticket.read.assigned") || tenantWide())) {
            throw ApiFailure.missing();
        }
    }

    boolean editsDraft() { return owns() && has("ticket.draft.edit"); }

    boolean triages() { return tenantWide() && has("ticket.triage"); }

    boolean assigns() { return tenantWide() && has("ticket.assign"); }

    boolean managesCancellation() { return tenantWide() && has("ticket.cancel.manage"); }

    boolean transitionActor(Action action) {
        return switch (action) {
            case SUBMIT -> editsDraft();
            case ASSIGN -> assigns();
            case START, WAIT, RESUME, RESOLVE -> assigned() && has("ticket.work");
            case CLOSE, REOPEN -> owns() && has("ticket.finish.self") || tenantWide() && has("ticket.finish.manage");
            case CANCEL -> owns() && has("ticket.cancel.self") || managesCancellation();
        };
    }

    boolean transitionAllowed(Action action, LocalDateTime now) {
        Status state = status();
        return ticket.archivedAt() == null
                && TicketWorkflow.next(state, action) != null
                && (action != Action.REOPEN || TicketWorkflow.reopenAvailable(ticket.lastResolvedAt(), now))
                && (action != Action.CANCEL || TicketWorkflow.requesterCanCancel(state) || managesCancellation());
    }

    boolean commentActor(Visibility visibility) {
        return switch (visibility) {
            case PUBLIC -> has("ticket.comment.public") && (owns() || assigned() || tenantWide());
            case INTERNAL -> has("ticket.comment.internal") && (assigned() || tenantWide());
        };
    }

    boolean commentsOpen() { return ticket.archivedAt() == null && TicketWorkflow.commentsOpen(status()); }

    boolean assignmentOpen() {
        return ticket.archivedAt() == null
                && (TicketWorkflow.queued(status()) || TicketWorkflow.activeAssignment(status()));
    }

    boolean triageOpen() { return ticket.archivedAt() == null && TicketWorkflow.queued(status()); }

    Status status() { return Status.valueOf(ticket.status()); }

    static void require(boolean allowed) {
        if (!allowed) throw ApiFailure.denied();
    }

    private boolean has(String permission) { return scope.access().permissionCodes().contains(permission); }
}
