package com.casecircuit.sla.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.sla.domain.WorkCalendar;
import com.casecircuit.sla.persistence.SlaMapper;
import com.casecircuit.sla.persistence.SlaMapper.Cycle;
import com.casecircuit.sla.persistence.SlaMapper.Policy;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.ticket.application.TicketQueries;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import static com.casecircuit.sla.application.SlaManagement.utc;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class SlaQueries {
    public enum State { RUNNING, PAUSED, AT_RISK, OVERDUE, COMPLETED, CANCELLED }
    public enum Result { PENDING, MET, BREACHED, NOT_APPLICABLE }
    public enum Applicability { NOT_STARTED, NOT_APPLICABLE, TRACKED }
    public record Metric(int budgetMinutes, long workSeconds, long remainingSeconds, Instant dueAt, Instant completedAt,
                         Instant pausedAt, Instant breachedAt, Instant warningAt, State state, Result result) {}
    public record CycleView(int cycleNo, Instant openedAt, Instant endedAt, String endKind, UUID policyId, Metric response,
                            Metric resolution, Instant lastResumedAt) {}
    public record History(Instant asOf, Applicability applicability, List<CycleView> cycles) {}

    private final SlaMapper mapper;
    private final TicketQueries tickets;
    private final TenantContext context;
    private final SlaManagement management;
    private final Clock clock;

    SlaQueries(SlaMapper mapper, TicketQueries tickets, TenantContext context, SlaManagement management, Clock clock) {
        this.mapper = mapper;
        this.tickets = tickets;
        this.context = context;
        this.management = management;
        this.clock = clock;
    }

    public History history(UUID ticketId, CursorPage.Request page) {
        var ticket = tickets.detail(ticketId);
        var scope = context.current();
        scope.access().require("sla.read");
        var now = Input.utcNow(clock);
        var after = page.after() == null ? null : Integer.valueOf(page.after());
        var policies = new HashMap<UUID, Policy>();
        var calendars = new HashMap<UUID, WorkCalendar>();
        var cycles = mapper.cycles(scope.tenantId(), ticketId, after, page.size()).stream()
                .map(cycle -> {
                    var policy = policies.computeIfAbsent(cycle.policyId(), id -> mapper.policy(scope.tenantId(), id));
                    var calendar = calendars.computeIfAbsent(policy.calendarId(),
                            id -> management.restore(mapper.calendar(scope.tenantId(), id)));
                    return view(cycle, policy, calendar, now);
                }).toList();
        var applicability = !cycles.isEmpty() || after != null ? Applicability.TRACKED
                : ticket.status().equals("DRAFT") ? Applicability.NOT_STARTED : Applicability.NOT_APPLICABLE;
        return new History(utc(now), applicability, cycles);
    }

    private CycleView view(Cycle row, Policy policy, WorkCalendar calendar, LocalDateTime now) {
        Metric response = null;
        if (row.responseDueAt() != null) {
            long elapsed = row.responseWorkSeconds() == null ? TicketSla.work(calendar, row.openedAt(), now) : row.responseWorkSeconds();
            response = metric(policy.responseMinutes(), elapsed, row.responseDueAt(), row.respondedAt(), null,
                    row.responseWarningAt(), row.responseBreachedAt(), row.endedAt(), now);
        }
        long resolvedWork = row.resolutionWorkSeconds();
        if (row.pausedAt() == null && row.endedAt() == null) resolvedWork += TicketSla.work(calendar, row.lastResumedAt(), now);
        var resolution = metric(policy.resolutionMinutes(), resolvedWork, row.resolutionDueAt(),
                "RESOLVED".equals(row.endKind()) ? row.endedAt() : null, row.pausedAt(), row.resolutionWarningAt(),
                row.resolutionBreachedAt(), row.endedAt(), now);
        return new CycleView(row.cycleNo(), utc(row.openedAt()), utc(row.endedAt()), row.endKind(), row.policyId(), response,
                resolution, utc(row.lastResumedAt()));
    }

    private static Metric metric(int budget, long worked, LocalDateTime due, LocalDateTime completed, LocalDateTime paused,
            LocalDateTime warning, LocalDateTime breach, LocalDateTime cycleEnd, LocalDateTime now) {
        if (breach == null && cycleEnd == null && completed == null && paused == null && due != null && now.isAfter(due)) breach = due;
        State state;
        if (completed != null) state = State.COMPLETED;
        else if (cycleEnd != null) state = State.CANCELLED;
        else if (paused != null) state = State.PAUSED;
        else if (breach != null) state = State.OVERDUE;
        else if (warning != null && !now.isBefore(warning)) state = State.AT_RISK;
        else state = State.RUNNING;
        Result result = breach != null ? Result.BREACHED : completed != null ? Result.MET
                : cycleEnd != null ? Result.NOT_APPLICABLE : Result.PENDING;
        return new Metric(budget, worked, Math.max(0, TicketSla.budget(budget) - worked), utc(due), utc(completed),
                utc(paused), utc(breach), utc(warning), state, result);
    }
}
