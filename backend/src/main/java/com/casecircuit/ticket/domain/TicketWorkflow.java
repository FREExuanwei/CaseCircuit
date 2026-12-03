package com.casecircuit.ticket.domain;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;

import static com.casecircuit.ticket.domain.TicketWorkflow.Action.*;
import static com.casecircuit.ticket.domain.TicketWorkflow.Status.*;

public final class TicketWorkflow {
    public enum Status { DRAFT, SUBMITTED, ASSIGNED, IN_PROGRESS, PENDING, RESOLVED, CLOSED, REOPENED, CANCELLED }
    public enum Action { SUBMIT, ASSIGN, START, WAIT, RESUME, RESOLVE, CLOSE, REOPEN, CANCEL }
    public enum Priority { P1, P2, P3, P4 }
    public enum Visibility { PUBLIC, INTERNAL }
    public enum WaitingReason { WAITING_REQUESTER, WAITING_EXTERNAL }

    public static final Duration REOPEN_WINDOW = Duration.ofHours(168);

    private static final Map<Status, Map<Action, Status>> TRANSITIONS = Map.of(
            DRAFT, Map.of(SUBMIT, SUBMITTED, CANCEL, CANCELLED),
            SUBMITTED, Map.of(ASSIGN, ASSIGNED, CANCEL, CANCELLED),
            ASSIGNED, Map.of(START, IN_PROGRESS, CANCEL, CANCELLED),
            IN_PROGRESS, Map.of(WAIT, PENDING, RESOLVE, RESOLVED, CANCEL, CANCELLED),
            PENDING, Map.of(RESUME, IN_PROGRESS, CANCEL, CANCELLED),
            RESOLVED, Map.of(CLOSE, CLOSED, REOPEN, REOPENED),
            CLOSED, Map.of(REOPEN, REOPENED),
            REOPENED, Map.of(ASSIGN, ASSIGNED, CANCEL, CANCELLED));

    private TicketWorkflow() {}

    public static Status next(Status state, Action action) {
        return TRANSITIONS.getOrDefault(state, Map.of()).get(action);
    }

    public static boolean reopenAvailable(LocalDateTime lastResolvedAt, LocalDateTime now) {
        return lastResolvedAt != null && now.isBefore(lastResolvedAt.plus(REOPEN_WINDOW));
    }

    public static boolean queued(Status status) { return status == SUBMITTED || status == REOPENED; }

    public static boolean activeAssignment(Status status) {
        return status == ASSIGNED || status == IN_PROGRESS || status == PENDING;
    }

    public static boolean commentsOpen(Status status) { return queued(status) || activeAssignment(status); }

    public static boolean requesterCanCancel(Status status) { return status == DRAFT || status == SUBMITTED; }
}
