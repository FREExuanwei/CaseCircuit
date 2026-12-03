package com.casecircuit.analytics.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.casecircuit.analytics.application.Analytics;
import com.casecircuit.analytics.persistence.AnalyticsMapper.Workload;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiResponse;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.common.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile(PhaseTwoConfiguration.PROFILE)
@RequestMapping("/api/v1/tenants/{tenantId}/analytics")
class AnalyticsController {
    record WorkloadMeta(String requestId, String nextCursor, int limit, Instant asOf) {}
    record WorkloadPage(List<Workload> data, WorkloadMeta meta) {}

    private final Analytics reports;
    private final CursorPage pages;

    AnalyticsController(Analytics reports, CursorPage pages) {
        this.reports = reports;
        this.pages = pages;
    }

    @GetMapping("/summary")
    ApiResponse<Analytics.Summary> summary(@RequestParam LocalDate from, @RequestParam LocalDate to,
            @RequestParam(required = false) UUID categoryId, HttpServletRequest request) {
        return ApiResponse.of(reports.summary(from, to, categoryId), RequestIdFilter.getRequestId(request));
    }

    @GetMapping("/trends")
    ApiResponse<Analytics.Trends> trends(@RequestParam LocalDate from, @RequestParam LocalDate to,
            @RequestParam(required = false) UUID categoryId, HttpServletRequest request) {
        return ApiResponse.of(reports.trends(from, to, categoryId), RequestIdFilter.getRequestId(request));
    }

    @GetMapping("/workload")
    WorkloadPage workload(@RequestParam LocalDate from, @RequestParam LocalDate to,
            @RequestParam(required = false) UUID categoryId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, from + "/" + to + "/" + categoryId, cursor, limit);
        var measured = reports.workload(from, to, categoryId, page.afterId(), page.size());
        var result = page.result(measured.rows(), row -> row.membershipId().toString());
        var meta = result.meta();
        return new WorkloadPage(result.data(), new WorkloadMeta(meta.requestId(), meta.nextCursor(), meta.limit(), measured.asOf()));
    }
}
