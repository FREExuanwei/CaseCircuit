package com.casecircuit.analytics.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.casecircuit.analytics.persistence.AnalyticsMapper;
import com.casecircuit.analytics.persistence.AnalyticsMapper.*;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.tenant.persistence.TenantMapper;
import com.casecircuit.ticket.persistence.TicketMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class Analytics {
    private static final Set<String> QUEUED = Set.of("SUBMITTED", "REOPENED");
    private static final Set<String> WORKING = Set.of("ASSIGNED", "IN_PROGRESS", "PENDING");
    private static final Set<String> COMPLETED = Set.of("RESOLVED", "CLOSED");

    public record Accuracy(long met, long eligible, BigDecimal rate, long breached) {}
    public record Summary(LocalDate from, LocalDate to, String reportZone, Instant asOf,
                          long totalSubmitted, long newTickets, long cancelled, long queued, long working,
                          long completed, long backlog, long resolvedCycles, BigDecimal medianResolutionWorkMinutes,
                          long resolutionSamples, BigDecimal averageResponseWorkMinutes, BigDecimal averageResolutionWorkMinutes,
                          Accuracy responseSla, Accuracy resolutionSla, List<CategoryTotal> categoryTotals,
                          List<StatusTotal> statusTotals, List<PriorityTotal> priorityTotals) {}
    public record Trends(LocalDate from, LocalDate to, String reportZone, Instant asOf, List<Bucket> buckets) {}
    public record WorkloadView(Instant asOf, List<Workload> rows) {}
    private record Window(LocalDate from, LocalDate to, ZoneId zone, Instant now, Range range) {}

    private final AnalyticsMapper reports;
    private final TenantContext tenants;
    private final TenantMapper organizations;
    private final TicketMapper tickets;
    private final Clock clock;

    Analytics(AnalyticsMapper reports, TenantContext tenants, TenantMapper organizations, TicketMapper tickets, Clock clock) {
        this.reports = reports;
        this.tenants = tenants;
        this.organizations = organizations;
        this.tickets = tickets;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary summary(LocalDate from, LocalDate to, UUID category) {
        var window = window(from, to, category);
        var counts = reports.statusTotals(window.range());
        var volume = reports.volume(window.range());
        var response = reports.response(window.range());
        var resolution = reports.resolution(window.range());
        long queued = total(counts, QUEUED);
        long working = total(counts, WORKING);
        return new Summary(from, to, window.zone().getId(), window.now(), volume.submitted(), volume.submitted(),
                volume.cancelled(), queued, working, total(counts, COMPLETED), queued + working,
                reports.resolvedCycles(window.range()), minutes(resolution.medianWorkSeconds()), resolution.completed(),
                minutes(response.averageWorkSeconds()), minutes(resolution.averageWorkSeconds()), accuracy(response),
                accuracy(resolution), reports.categoryTotals(window.range()), counts, reports.priorityTotals(window.range()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Trends trends(LocalDate from, LocalDate to, UUID category) {
        var window = window(from, to, category);
        var days = from.datesUntil(to).map(day -> new Day(day, utc(day, window.zone()), utc(day.plusDays(1), window.zone()))).toList();
        return new Trends(from, to, window.zone().getId(), window.now(), reports.trends(window.range(), days));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WorkloadView workload(LocalDate from, LocalDate to, UUID category, UUID afterId, int size) {
        var window = window(from, to, category);
        return new WorkloadView(window.now(), reports.workload(window.range(), afterId, size));
    }

    private Window window(LocalDate from, LocalDate to, UUID category) {
        var scope = tenants.current();
        scope.access().require("analytics.read");
        if (from == null || to == null || !from.isBefore(to) || ChronoUnit.DAYS.between(from, to) > 90
                || from.getYear() < 1000 || to.getYear() > 9999) {
            throw ApiFailure.invalid("Select an ordered reporting date range of 1 to 90 days.");
        }
        if (category != null && tickets.category(scope.tenantId(), category) == null) throw ApiFailure.missing();
        var tenant = organizations.tenant(scope.tenantId());
        if (tenant == null) throw ApiFailure.missing();
        var zone = ZoneId.of(tenant.reportZone());
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var range = new Range(scope.tenantId(), category, utc(from, zone), utc(to, zone),
                LocalDateTime.ofInstant(now, ZoneOffset.UTC));
        return new Window(from, to, zone, now, range);
    }

    private static LocalDateTime utc(LocalDate date, ZoneId zone) {
        return LocalDateTime.ofInstant(date.atStartOfDay(zone).toInstant(), ZoneOffset.UTC);
    }

    private static long total(List<StatusTotal> counts, Set<String> statuses) {
        return counts.stream().filter(row -> statuses.contains(row.status())).mapToLong(StatusTotal::count).sum();
    }

    private static Accuracy accuracy(SlaTotals totals) {
        var rate = totals.eligible() == 0 ? null : BigDecimal.valueOf(totals.met())
                .divide(BigDecimal.valueOf(totals.eligible()), 6, RoundingMode.HALF_UP);
        return new Accuracy(totals.met(), totals.eligible(), rate, totals.breached());
    }

    private static BigDecimal minutes(BigDecimal seconds) {
        return seconds == null ? null : seconds.divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
    }
}
