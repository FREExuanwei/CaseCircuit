package com.casecircuit.sla.application;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import com.casecircuit.audit.application.AuditTrail;
import com.casecircuit.common.infrastructure.CommandReceipts;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.sla.domain.WorkCalendar;
import com.casecircuit.sla.domain.WorkCalendar.ExceptionDay;
import com.casecircuit.sla.domain.WorkCalendar.Interval;
import com.casecircuit.sla.persistence.SlaMapper;
import com.casecircuit.sla.persistence.SlaMapper.Calendar;
import com.casecircuit.sla.persistence.SlaMapper.Policy;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.tenant.application.TenantContext.Scope;
import com.casecircuit.tenant.persistence.TenantMapper;
import com.casecircuit.ticket.domain.TicketWorkflow.Priority;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class SlaManagement {
    private static final int MAX_BUDGET_MINUTES = 525_600;
    private static final int DEFAULT_WARNING_PCT = 80;
    private static final List<Interval> DEFAULT_DAY = List.of(new Interval("09:00", "17:00"));
    private static final Map<Integer, List<Interval>> DEFAULT_WEEK = Map.of(
            1, DEFAULT_DAY, 2, DEFAULT_DAY, 3, DEFAULT_DAY, 4, DEFAULT_DAY, 5, DEFAULT_DAY);

    public record CalendarInput(String key, int baseRevision, String zoneId, Map<Integer, List<Interval>> weeklyIntervals,
                                List<ExceptionDay> exceptions) {}
    public record PolicyInput(Priority priority, int baseRevision, String name, UUID calendarId, Integer responseMinutes,
                              Integer resolutionMinutes, Integer warningPct, boolean active) {}
    public record CalendarView(UUID id, String key, int revision, String zoneId, Map<Integer, List<Interval>> weeklyIntervals,
                               List<ExceptionDay> exceptions, String tzdbVersion, LocalDate rulesFrom, LocalDate rulesUntil,
                               Instant createdAt) {}
    public record PolicyView(UUID id, String name, String priority, int revision, UUID calendarId, int responseMinutes,
                             int resolutionMinutes, int warningPct, Instant effectiveAt, Instant retiredAt, boolean active) {}

    private final SlaMapper mapper;
    private final TenantContext tenantContext;
    private final TenantMapper tenants;
    private final IdentityService identities;
    private final CommandReceipts receipts;
    private final AuditTrail audit;
    private final JsonMapper json;
    private final Clock clock;

    SlaManagement(SlaMapper mapper, TenantContext tenantContext, TenantMapper tenants, IdentityService identities,
            CommandReceipts receipts, AuditTrail audit, JsonMapper json, Clock clock) {
        this.mapper = mapper;
        this.tenantContext = tenantContext;
        this.tenants = tenants;
        this.identities = identities;
        this.receipts = receipts;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void initialize(UUID tenantId, String zoneId) {
        var now = Input.utcNow(clock);
        var calendar = insertCalendar(tenantId, "default", 1, zoneId, DEFAULT_WEEK, List.of(), now);
        seed(tenantId, Priority.P1, calendar.id(), 30, 240, now);
        seed(tenantId, Priority.P2, calendar.id(), 60, 480, now);
        seed(tenantId, Priority.P3, calendar.id(), 240, 960, now);
        seed(tenantId, Priority.P4, calendar.id(), 480, 2400, now);
    }

    private void seed(UUID tenantId, Priority priority, UUID calendarId, int response, int resolution, LocalDateTime now) {
        mapper.insertPolicy(tenantId, new Policy(UUID.randomUUID(), defaultName(priority), priority.name(), 1, calendarId,
                response, resolution, DEFAULT_WARNING_PCT, now, null, now));
    }

    public List<CalendarView> calendars(String key, boolean latest, CursorPage.Request page) {
        var scope = tenantContext.current();
        scope.access().require("sla.manage");
        return mapper.calendars(scope.tenantId(), key == null ? null : calendarKey(key), latest, page.afterId(), page.size()).stream()
                .map(this::view).toList();
    }

    public List<PolicyView> policies(Priority priority, Boolean active, boolean latest, CursorPage.Request page) {
        var scope = tenantContext.current();
        scope.access().require("sla.manage");
        return mapper.policies(scope.tenantId(), priority == null ? null : priority.name(), active, latest, page.afterId(), page.size())
                .stream().map(SlaManagement::view).toList();
    }

    @Transactional
    public CalendarView publishCalendar(CalendarInput raw, String key) {
        var scope = lockManagement();
        if (raw.zoneId() == null || raw.zoneId().length() > 80 || raw.weeklyIntervals() == null) {
            throw ApiFailure.invalid("Provide a time zone and weekly working intervals.");
        }
        var days = raw.exceptions() == null ? List.<ExceptionDay>of() : raw.exceptions();
        if (days.size() > 1000 || days.stream().anyMatch(day -> day == null || day.date() == null
                || (day.label() != null && (day.label().codePointCount(0, day.label().length()) > 100
                        || day.label().codePoints().anyMatch(Character::isISOControl))))) {
            throw ApiFailure.invalid("Provide up to 1000 dated exceptions with labels of at most 100 characters.");
        }
        var input = new CalendarInput(calendarKey(raw.key()), raw.baseRevision(), raw.zoneId(), new TreeMap<>(raw.weeklyIntervals()),
                days.stream().sorted(Comparator.comparing(ExceptionDay::date)).toList());
        return receipts.apply(scope.principal().id(), scope.tenantId(), "sla.calendar:" + input.key(), key, input,
                CalendarView.class, () -> {
                    var latest = mapper.latestCalendar(scope.tenantId(), input.key());
                    requireRevision(input.baseRevision(), latest == null ? 0 : latest.revision());
                    var calendar = insertCalendar(scope.tenantId(), input.key(), input.baseRevision() + 1, input.zoneId(),
                            input.weeklyIntervals(), input.exceptions(), Input.utcNow(clock));
                    log(scope, "SLA_CALENDAR_PUBLISHED", "BUSINESS_CALENDAR", calendar.id());
                    return view(calendar);
                });
    }

    @Transactional
    public PolicyView publishPolicy(PolicyInput input, String key) {
        var scope = lockManagement();
        if (input.priority() == null) throw ApiFailure.invalid("Select a priority.");
        return receipts.apply(scope.principal().id(), scope.tenantId(), "sla.policy:" + input.priority(), key, input,
                PolicyView.class, () -> applyPolicy(scope, input));
    }

    private PolicyView applyPolicy(Scope scope, PolicyInput input) {
        UUID tenantId = scope.tenantId();
        String priority = input.priority().name();
        var latest = mapper.latestPolicy(tenantId, priority);
        requireRevision(input.baseRevision(), latest == null ? 0 : latest.revision());

        var now = Input.utcNow(clock);
        var name = input.name() == null ? defaultName(input.priority()) : input.name().strip();
        UUID calendarId = input.calendarId();
        Integer response = input.responseMinutes();
        Integer resolution = input.resolutionMinutes();
        Integer warningPct = input.warningPct() == null ? DEFAULT_WARNING_PCT : input.warningPct();
        if (input.active()) {
            validatePolicy(tenantId, name, calendarId, response, resolution, warningPct, now);
        } else {
            if (latest == null) throw ApiFailure.invalid("Publish the policy before disabling it.");
            if (latest.retiredAt() != null) return view(latest);
            name = latest.name();
            calendarId = latest.calendarId();
            response = latest.responseMinutes();
            resolution = latest.resolutionMinutes();
            warningPct = latest.warningPct();
        }
        var current = mapper.activePolicy(tenantId, priority);
        if (current != null && mapper.retirePolicy(tenantId, current.id(), now) != 1) {
            throw new IllegalStateException("Active SLA policy failed to retire under lock.");
        }
        var next = new Policy(UUID.randomUUID(), name, priority, input.baseRevision() + 1, calendarId,
                response, resolution, warningPct, now, input.active() ? null : now, now);
        mapper.insertPolicy(tenantId, next);
        log(scope, input.active() ? "SLA_POLICY_PUBLISHED" : "SLA_POLICY_DISABLED", "SLA_POLICY", next.id());
        return view(next);
    }

    private void validatePolicy(UUID tenantId, String name, UUID calendarId, Integer response, Integer resolution,
            int warningPct, LocalDateTime now) {
        if (name.isEmpty() || name.codePointCount(0, name.length()) > 100 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw ApiFailure.invalid("Provide a policy name of 1 to 100 characters.");
        }
        if (!validBudget(response) || !validBudget(resolution) || warningPct < 1 || warningPct > 99) {
            throw ApiFailure.invalid("Set positive SLA budgets up to 525600 minutes and a warning between 1 and 99 percent.");
        }
        var calendar = calendarId == null ? null : mapper.calendar(tenantId, calendarId);
        if (calendar == null || calendar.rulesUntil().isBefore(now.toLocalDate().plusYears(1))) {
            throw ApiFailure.invalid("Choose a calendar version in this organization covering at least the next year.");
        }
        try {
            restore(calendar).deadline(utc(now), Math.max(response, resolution) * 60L);
        } catch (IllegalArgumentException | DateTimeException failure) {
            throw ApiFailure.invalid("The work calendar cannot cover the requested SLA budgets.");
        }
    }

    private Calendar insertCalendar(UUID tenantId, String key, int revision, String zoneId,
            Map<Integer, List<Interval>> weekly, List<ExceptionDay> exceptions, LocalDateTime now) {
        WorkCalendar calendar;
        try {
            calendar = WorkCalendar.freeze(zoneId, weekly, exceptions, utc(now));
        } catch (IllegalArgumentException | DateTimeException failure) {
            throw ApiFailure.invalid("Check the time zone, working intervals and exception dates.");
        }
        var snapshot = calendar.snapshot();
        var row = new Calendar(UUID.randomUUID(), key, revision, zoneId, snapshot.tzdbVersion(),
                json.writeValueAsString(snapshot), snapshot.rulesFrom(), snapshot.rulesUntil(),
                json.writeValueAsString(snapshot.weeklyIntervals()), now);
        mapper.insertCalendar(tenantId, row);
        snapshot.exceptions().forEach(exception -> mapper.insertException(tenantId, row.id(),
                new SlaMapper.ExceptionDay(exception.date(), json.writeValueAsString(exception.intervals()), exception.label())));
        return row;
    }

    WorkCalendar restore(Calendar row) { return WorkCalendar.restore(snapshot(row)); }

    private WorkCalendar.Snapshot snapshot(Calendar row) { return json.readValue(row.zoneRules(), WorkCalendar.Snapshot.class); }

    private CalendarView view(Calendar row) {
        var detail = snapshot(row);
        return new CalendarView(row.id(), row.key(), row.revision(), row.zoneId(), detail.weeklyIntervals(), detail.exceptions(),
                row.tzdbVersion(), row.rulesFrom(), row.rulesUntil(), utc(row.createdAt()));
    }

    private static PolicyView view(Policy row) {
        return new PolicyView(row.id(), row.name(), row.priority(), row.revision(), row.calendarId(), row.responseMinutes(),
                row.resolutionMinutes(), row.warningPct(), utc(row.effectiveAt()), utc(row.retiredAt()), row.retiredAt() == null);
    }

    private Scope lockManagement() {
        var initial = tenantContext.current();
        initial.access().require("sla.manage");
        identities.lock(initial.principal());
        if (tenants.lockTenant(initial.tenantId()) == null) throw ApiFailure.missing();
        var scope = tenantContext.resolve(initial.tenantId(), initial.principal());
        scope.access().require("sla.manage");
        return scope;
    }

    private void log(Scope scope, String action, String type, UUID id) {
        audit.record(scope.tenantId(), scope.principal().id(), scope.access().membershipId(), action, type, id, null);
    }

    private static boolean validBudget(Integer value) { return value != null && value > 0 && value <= MAX_BUDGET_MINUTES; }

    static Instant utc(LocalDateTime time) { return time == null ? null : time.toInstant(ZoneOffset.UTC); }

    private static String defaultName(Priority priority) { return priority.name() + " SLA"; }

    private static String calendarKey(String key) {
        if (key == null || !key.matches("[a-z0-9](?:[a-z0-9_-]{0,49})")) {
            throw ApiFailure.invalid("Enter a calendar key of 1 to 50 lowercase letters, digits, hyphens or underscores.");
        }
        return key;
    }

    private static void requireRevision(int requested, int actual) {
        if (requested < 0) throw ApiFailure.invalid("The base revision must be non-negative.");
        if (requested != actual) throw ApiFailure.conflict("REVISION_CONFLICT", "Refresh the latest SLA configuration revision.");
    }
}
