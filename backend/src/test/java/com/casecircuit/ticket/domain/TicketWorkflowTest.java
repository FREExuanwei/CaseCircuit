package com.casecircuit.ticket.domain;

import java.util.Arrays;
import java.time.LocalDateTime;

import com.casecircuit.ticket.domain.TicketWorkflow.Action;
import com.casecircuit.ticket.domain.TicketWorkflow.Status;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TicketWorkflowTest {
    @Test
    void preservesAllApprovedTransitionEdges() {
        var transitions = Arrays.stream(Status.values()).flatMap(state -> Arrays.stream(Action.values())
                .filter(action -> TicketWorkflow.next(state, action) != null)
                .map(action -> state + " " + action + " " + TicketWorkflow.next(state, action))).toList();

        assertThat(transitions).containsExactlyInAnyOrder(
                "DRAFT SUBMIT SUBMITTED", "DRAFT CANCEL CANCELLED",
                "SUBMITTED ASSIGN ASSIGNED", "SUBMITTED CANCEL CANCELLED",
                "ASSIGNED START IN_PROGRESS", "ASSIGNED CANCEL CANCELLED",
                "IN_PROGRESS WAIT PENDING", "IN_PROGRESS RESOLVE RESOLVED", "IN_PROGRESS CANCEL CANCELLED",
                "PENDING RESUME IN_PROGRESS", "PENDING CANCEL CANCELLED",
                "RESOLVED CLOSE CLOSED", "RESOLVED REOPEN REOPENED", "CLOSED REOPEN REOPENED",
                "REOPENED ASSIGN ASSIGNED", "REOPENED CANCEL CANCELLED");
        assertThat(Arrays.stream(Action.values()).allMatch(action -> transitions.stream()
                .anyMatch(transition -> transition.contains(" " + action + " ")))).isTrue();
    }

    @Test
    void reopenUsesAnExclusiveDeadlineAndTheOriginalResolutionTime() {
        var resolved = LocalDateTime.parse("2026-12-01T02:00:00");
        var deadline = resolved.plusHours(168);
        assertThat(TicketWorkflow.reopenAvailable(null, resolved)).isFalse();
        assertThat(TicketWorkflow.reopenAvailable(resolved, deadline.minusNanos(1_000))).isTrue();
        assertThat(TicketWorkflow.reopenAvailable(resolved, deadline)).isFalse();
        assertThat(TicketWorkflow.reopenAvailable(resolved, deadline.plusHours(1))).isFalse();
    }
}
