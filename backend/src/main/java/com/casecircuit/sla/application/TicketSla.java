package com.casecircuit.sla.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.casecircuit.audit.application.AuditTrail;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.notification.application.NotificationEvents;
import com.casecircuit.notification.domain.NotificationType;
import com.casecircuit.sla.domain.WorkCalendar;
import com.casecircuit.sla.persistence.SlaMapper;
import com.casecircuit.sla.persistence.SlaMapper.Cycle;
import com.casecircuit.sla.persistence.SlaMapper.Policy;
import com.casecircuit.ticket.domain.TicketWorkflow.Action;
import com.casecircuit.ticket.domain.TicketWorkflow.Visibility;
import com.casecircuit.ticket.persistence.TicketMapper.Ticket;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.casecircuit.sla.application.SlaManagement.utc;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
@Transactional(propagation = Propagation.MANDATORY)
public class TicketSla {
    enum Metric { RESPONSE, RESOLUTION }
    private enum Kind { WARNING, BREACH }

    private final SlaMapper mapper;
    private final SlaManagement management;
    private final AuditTrail audit;
    private final NotificationEvents notifications;
    private final Clock clock;

    TicketSla(SlaMapper mapper, SlaManagement management, AuditTrail audit, NotificationEvents notifications, Clock clock) {
        this.mapper = mapper;
        this.management = management;
        this.audit = audit;
        this.notifications = notifications;
        this.clock = clock;
    }

    public void onTransition(UUID tenantId, Ticket before, Ticket after, Action action, UUID actorMemberId) {
        var now = Input.utcNow(clock);
        if (action == Action.SUBMIT) {
            Policy policy = mapper.activePolicy(tenantId, after.priority());
            if (policy != null) insertCycle(tenantId, after, policy, now, now, actorMemberId);
            return;
        }
        if (action == Action.REOPEN) {
            var first = mapper.cycle(tenantId, after.id(), 1);
            if (first != null) insertCycle(tenantId, after, policy(tenantId, first.policyId()), now, now, actorMemberId);
            return;
        }
        if (before.cycleNo() == 0) return;
        var cycle = mapper.lockCycle(tenantId, after.id(), after.cycleNo());
        if (cycle == null || cycle.endedAt() != null) return;
        var timing = timing(tenantId, cycle);
        settle(tenantId, after, timing, now, actorMemberId);
        switch (action) {
            case WAIT -> {
                if ("WAITING_REQUESTER".equals(after.waitingReason())) timing.pause(now);
            }
            case RESUME -> timing.resume(now);
            case RESOLVE -> {
                timing.respond(now);
                timing.end(now, "RESOLVED", actorMemberId);
            }
            case CANCEL -> timing.end(now, "CANCELLED", null);
            default -> { }
        }
        save(tenantId, timing);
    }

    public void onAssignment(UUID tenantId, Ticket ticket, UUID actorMemberId) {
        tickCurrent(tenantId, ticket, actorMemberId, Input.utcNow(clock), false);
    }

    public void onComment(UUID tenantId, Ticket ticket, UUID actorMemberId, Visibility visibility, LocalDateTime occurredAt) {
        boolean publicAgentReply = visibility == Visibility.PUBLIC && actorMemberId.equals(ticket.assigneeMembershipId());
        tickCurrent(tenantId, ticket, actorMemberId, occurredAt, publicAgentReply);
    }

    public void onPriorityChange(UUID tenantId, Ticket before, Ticket after, UUID actorMemberId) {
        if (before.priority().equals(after.priority())) return;
        var now = Input.utcNow(clock);
        var first = mapper.lockCycle(tenantId, before.id(), 1);
        var next = mapper.activePolicy(tenantId, after.priority());
        if (first == null) {
            if (next != null) insertCycle(tenantId, after, next, earliest(before.firstSubmittedAt(), now), now, actorMemberId);
            return;
        }
        if (!now.isBefore(first.responseDueAt()) || !now.isBefore(first.resolutionDueAt())) {
            throw ApiFailure.conflict("SLA_PRIORITY_FROZEN", "Priority can change only before both original SLA deadlines.");
        }
        if (next == null) throw ApiFailure.conflict("SLA_POLICY_UNAVAILABLE", "Publish an active SLA policy for the proposed priority.");
        var timing = timing(tenantId, first);
        settle(tenantId, before, timing, now, actorMemberId);
        timing.reprioritize(next, calendar(tenantId, next));
        settle(tenantId, after, timing, now, actorMemberId);
        save(tenantId, timing);
    }

    public void settleScheduled(UUID tenantId, Ticket ticket, Cycle row, LocalDateTime now) {
        var timing = timing(tenantId, row);
        settle(tenantId, ticket, timing, now, null);
        save(tenantId, timing);
    }

    private void tickCurrent(UUID tenantId, Ticket ticket, UUID actor, LocalDateTime now, boolean respond) {
        if (ticket.cycleNo() == 0) return;
        var row = mapper.lockCycle(tenantId, ticket.id(), ticket.cycleNo());
        if (row == null || row.endedAt() != null) return;
        var timing = timing(tenantId, row);
        settle(tenantId, ticket, timing, now, actor);
        if (respond) timing.respond(now);
        save(tenantId, timing);
    }

    private void insertCycle(UUID tenantId, Ticket ticket, Policy policy, LocalDateTime openedAt,
            LocalDateTime now, UUID actor) {
        var row = new Cycle(UUID.randomUUID(), ticket.id(), policy.id(), ticket.cycleNo(), openedAt, null, null,
                null, null, null, null, null, null, 0, null, null, openedAt, null, null, 0, null, 1);
        var workCalendar = calendar(tenantId, policy);
        var timing = new Timing(row, policy, workCalendar, EnumSet.noneOf(Metric.class));
        timing.reprioritize(policy, workCalendar);
        mapper.insertCycle(tenantId, timing.row());
        settle(tenantId, ticket, timing, now, actor);
        // A priority change without a prior cycle can immediately record a historic breach.
        if (timing.responseBreach != null || timing.resolutionBreach != null || !timing.warnings.isEmpty()) save(tenantId, timing);
    }

    private Timing timing(UUID tenantId, Cycle row) {
        var policy = policy(tenantId, row.policyId());
        var warnings = EnumSet.noneOf(Metric.class);
        for (var record : mapper.milestones(tenantId, row.id())) {
            if (record.kind().equals(Kind.WARNING.name())) warnings.add(Metric.valueOf(record.metric()));
        }
        return new Timing(row, policy, calendar(tenantId, policy), warnings);
    }

    private Policy policy(UUID tenantId, UUID id) {
        var policy = mapper.policy(tenantId, id);
        if (policy == null) throw new IllegalStateException("SLA cycle policy is unavailable.");
        return policy;
    }

    private WorkCalendar calendar(UUID tenantId, Policy policy) {
        var row = mapper.calendar(tenantId, policy.calendarId());
        if (row == null) throw new IllegalStateException("SLA policy calendar is unavailable.");
        return management.restore(row);
    }

    private void settle(UUID tenantId, Ticket ticket, Timing timing, LocalDateTime now, UUID actor) {
        if (timing.endedAt != null) return;
        if (timing.respondedAt == null && timing.responseDue != null && timing.responseBreach == null) {
            timing.responseBreach = settleMetric(tenantId, ticket, timing, Metric.RESPONSE,
                    timing.responseDue, timing.responseWarning, now, actor);
        }
        if (timing.pausedAt == null && timing.resolutionDue != null && timing.resolutionBreach == null) {
            timing.resolutionBreach = settleMetric(tenantId, ticket, timing, Metric.RESOLUTION,
                    timing.resolutionDue, timing.resolutionWarning, now, actor);
        }
    }

    private LocalDateTime settleMetric(UUID tenantId, Ticket ticket, Timing timing, Metric metric, LocalDateTime due,
            LocalDateTime warn, LocalDateTime now, UUID actor) {
        if (now.isAfter(due)) {
            record(tenantId, ticket, timing.original, metric, Kind.BREACH, due, now, actor);
            return due;
        }
        if (warn != null && !now.isBefore(warn) && timing.warnings.add(metric)) {
            record(tenantId, ticket, timing.original, metric, Kind.WARNING, warn, now, actor);
        }
        return null;
    }

    private void record(UUID tenantId, Ticket ticket, Cycle cycle, Metric metric, Kind kind, LocalDateTime effectiveAt,
            LocalDateTime now, UUID actor) {
        var eventId = UUID.randomUUID();
        mapper.insertMilestone(tenantId, new SlaMapper.Milestone(eventId, cycle.id(), metric.name(), kind.name(), effectiveAt, now));
        var recipients = new LinkedHashSet<>(mapper.dispatchRecipients(tenantId));
        if (ticket.assigneeMembershipId() != null) {
            var active = mapper.activeRecipient(tenantId, ticket.assigneeMembershipId());
            if (active != null) recipients.add(active);
        }
        recipients.remove(actor);
        var eventKey = "sla:" + cycle.id() + ":" + metric.name() + ":" + kind.name();
        var eventType = kind == Kind.WARNING ? NotificationType.SLA_WARNING : NotificationType.SLA_BREACH;
        notifications.sla(tenantId, eventId, ticket.id(), eventKey, eventType, recipients,
                Map.of("ticketId", ticket.id(), "cycleNo", cycle.cycleNo(), "metric", metric,
                        "kind", kind, "effectiveAt", utc(effectiveAt)), now);
        audit.recordSystem(tenantId, "SLA_" + metric.name() + "_" + kind.name(), "TICKET", ticket.id(), eventId);
    }

    private void save(UUID tenantId, Timing timing) {
        var next = timing.row();
        if (!next.equals(timing.original) && mapper.updateCycle(tenantId, next, timing.original.version()) != 1) {
            throw new IllegalStateException("SLA cycle changed while locked.");
        }
    }

    static long work(WorkCalendar calendar, LocalDateTime from, LocalDateTime until) {
        if (!until.isAfter(from)) return 0;
        try {
            return calendar.workingSeconds(utc(from), utc(until));
        } catch (IllegalArgumentException failure) {
            throw calculationUnavailable();
        }
    }

    static long budget(int minutes) { return minutes * 60L; }

    private static long warningBudget(long budget, Policy policy) { return (budget * policy.warningPct() + 99) / 100; }

    private static LocalDateTime date(Instant instant) { return LocalDateTime.ofInstant(instant, ZoneOffset.UTC); }

    private static LocalDateTime earliest(LocalDateTime first, LocalDateTime second) {
        if (first == null) return second;
        return second == null || first.isBefore(second) ? first : second;
    }

    private static ApiFailure calculationUnavailable() {
        return new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "SLA_CALCULATION_UNAVAILABLE",
                "The published calendar does not cover this SLA calculation.");
    }

    private static final class Timing {
        private final Cycle original;
        private final Set<Metric> warnings;
        private Policy policy;
        private WorkCalendar calendar;
        private LocalDateTime responseDue;
        private LocalDateTime respondedAt;
        private Long responseWork;
        private LocalDateTime responseWarning;
        private LocalDateTime responseBreach;
        private LocalDateTime resolutionDue;
        private long resolutionWork;
        private LocalDateTime resolutionWarning;
        private LocalDateTime resolutionBreach;
        private LocalDateTime lastResumed;
        private LocalDateTime pausedAt;
        private LocalDateTime endedAt;
        private String endKind;
        private UUID resolvedBy;

        Timing(Cycle original, Policy policy, WorkCalendar calendar, Set<Metric> warnings) {
            this.original = original;
            this.policy = policy;
            this.calendar = calendar;
            this.warnings = warnings;
            responseDue = original.responseDueAt();
            respondedAt = original.respondedAt();
            responseWork = original.responseWorkSeconds();
            responseWarning = original.responseWarningAt();
            responseBreach = original.responseBreachedAt();
            resolutionDue = original.resolutionDueAt();
            resolutionWork = original.resolutionWorkSeconds();
            resolutionWarning = original.resolutionWarningAt();
            resolutionBreach = original.resolutionBreachedAt();
            lastResumed = original.lastResumedAt();
            pausedAt = original.pausedAt();
            endedAt = original.endedAt();
            endKind = original.endKind();
            resolvedBy = original.resolvedBy();
        }

        void reprioritize(Policy next, WorkCalendar nextCalendar) {
            policy = next;
            calendar = nextCalendar;
            if (original.cycleNo() == 1) {
                long budget = budget(policy.responseMinutes());
                responseDue = deadline(original.openedAt(), budget);
                responseWarning = deadline(original.openedAt(), warningBudget(budget, policy));
            }
            resolutionTargets(original.openedAt());
        }

        void pause(LocalDateTime now) {
            resolutionWork += work(calendar, lastResumed, now);
            pausedAt = now;
            if (resolutionBreach == null) resolutionDue = null;
            resolutionWarning = null;
        }

        void resume(LocalDateTime now) {
            if (pausedAt == null) return;
            pausedAt = null;
            lastResumed = now;
            if (resolutionBreach == null) resolutionTargets(now);
        }

        void respond(LocalDateTime now) {
            if (responseDue == null || respondedAt != null) return;
            respondedAt = now;
            responseWork = work(calendar, original.openedAt(), now);
        }

        void end(LocalDateTime now, String kind, UUID member) {
            if (pausedAt == null) resolutionWork += work(calendar, lastResumed, now);
            if (responseDue != null && responseWork == null) responseWork = work(calendar, original.openedAt(), now);
            endedAt = now;
            endKind = kind;
            resolvedBy = member;
        }

        private void resolutionTargets(LocalDateTime start) {
            long total = budget(policy.resolutionMinutes());
            resolutionDue = deadline(start, Math.max(0, total - resolutionWork));
            resolutionWarning = deadline(start, Math.max(0, warningBudget(total, policy) - resolutionWork));
        }

        private LocalDateTime deadline(LocalDateTime start, long seconds) {
            try {
                return date(calendar.deadline(utc(start), seconds));
            } catch (IllegalArgumentException failure) {
                throw calculationUnavailable();
            }
        }

        private LocalDateTime nextCheck() {
            if (endedAt != null) return null;
            var response = respondedAt == null && responseBreach == null ? next(Metric.RESPONSE, responseDue, responseWarning) : null;
            var resolution = pausedAt == null && resolutionBreach == null ? next(Metric.RESOLUTION, resolutionDue, resolutionWarning) : null;
            return earliest(response, resolution);
        }

        private LocalDateTime next(Metric metric, LocalDateTime due, LocalDateTime warning) {
            if (due == null) return null;
            return warning != null && !warnings.contains(metric) ? warning : due.plusNanos(1_000);
        }

        Cycle row() {
            return new Cycle(original.id(), original.ticketId(), policy.id(), original.cycleNo(), original.openedAt(), endedAt,
                    endKind, responseDue, respondedAt, responseWork, responseWarning, responseBreach, resolutionDue,
                    resolutionWork, resolutionWarning, resolutionBreach, lastResumed, pausedAt, nextCheck(), 0, resolvedBy,
                    original.version());
        }
    }
}
