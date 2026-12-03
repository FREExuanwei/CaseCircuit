package com.casecircuit.sla.web;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiResponse;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.common.web.RequestIdFilter;
import com.casecircuit.sla.application.SlaManagement;
import com.casecircuit.sla.application.SlaManagement.CalendarInput;
import com.casecircuit.sla.application.SlaManagement.CalendarView;
import com.casecircuit.sla.application.SlaManagement.PolicyInput;
import com.casecircuit.sla.application.SlaManagement.PolicyView;
import com.casecircuit.sla.application.SlaQueries;
import com.casecircuit.sla.domain.WorkCalendar.ExceptionDay;
import com.casecircuit.sla.domain.WorkCalendar.Interval;
import com.casecircuit.ticket.domain.TicketWorkflow.Priority;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}")
@Profile(PhaseTwoConfiguration.PROFILE)
class SlaController {
    private static final String CALENDARS = "/business-calendars";
    private static final String POLICIES = "/sla-policies";
    private static final String KEY = "Idempotency-Key";
    private static final String KEY_DOC = "Use a unique 16–80-character key and reuse it for retries of the same publication.";

    record CalendarPublish(@NotBlank String key, @NotNull Integer baseRevision, @NotBlank String zoneId,
                           @NotNull Map<Integer, List<Interval>> weeklyIntervals, List<ExceptionDay> exceptions) {}
    record PolicyPublish(@NotNull Priority priority, @NotNull Integer baseRevision, String name, String calendarId,
                         Integer responseMinutes, Integer resolutionMinutes, Integer warningPct, Boolean active) {}
    record CyclePage(List<SlaQueries.CycleView> data, CycleMeta meta) {}
    record CycleMeta(String requestId, String nextCursor, int limit, Instant asOf, SlaQueries.Applicability applicability) {}

    private final SlaManagement management;
    private final SlaQueries queries;
    private final CursorPage pages;

    SlaController(SlaManagement management, SlaQueries queries, CursorPage pages) {
        this.management = management;
        this.queries = queries;
        this.pages = pages;
    }

    @GetMapping(CALENDARS)
    CursorPage.Result<CalendarView> calendars(@RequestParam(required = false) String calendarKey,
            @RequestParam(defaultValue = "false") boolean latest,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, calendarKey + "\n" + latest, cursor, limit);
        return page.result(management.calendars(calendarKey, latest, page), row -> row.id().toString());
    }

    @PostMapping(CALENDARS)
    ResponseEntity<ApiResponse<CalendarView>> publishCalendar(@Valid @RequestBody CalendarPublish body,
            @Parameter(required = true, description = KEY_DOC) @RequestHeader(name = KEY, required = false) String key,
            HttpServletRequest request) {
        var out = management.publishCalendar(new CalendarInput(body.key(), body.baseRevision(), body.zoneId(),
                body.weeklyIntervals(), body.exceptions()), key);
        return ResponseEntity.created(URI.create(request.getRequestURI() + "?calendarKey=" + out.key())).body(reply(out, request));
    }

    @GetMapping(POLICIES)
    CursorPage.Result<PolicyView> policies(@RequestParam(required = false) Priority priority,
            @RequestParam(required = false) Boolean active, @RequestParam(defaultValue = "false") boolean latest,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, priority + "\n" + active + "\n" + latest, cursor, limit);
        return page.result(management.policies(priority, active, latest, page), row -> row.id().toString());
    }

    @PostMapping(POLICIES)
    ResponseEntity<ApiResponse<PolicyView>> publishPolicy(@Valid @RequestBody PolicyPublish body,
            @Parameter(required = true, description = KEY_DOC) @RequestHeader(name = KEY, required = false) String key,
            HttpServletRequest request) {
        var out = management.publishPolicy(new PolicyInput(body.priority(), body.baseRevision(), body.name(),
                body.calendarId() == null ? null : Input.uuid(body.calendarId()), body.responseMinutes(), body.resolutionMinutes(),
                body.warningPct(), body.active() == null || body.active()), key);
        return ResponseEntity.created(URI.create(request.getRequestURI() + "?priority=" + out.priority())).body(reply(out, request));
    }

    @GetMapping("/tickets/{ticketId}/sla")
    CyclePage cycles(@PathVariable String ticketId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, "", cursor, limit);
        var result = queries.history(Input.uuid(ticketId), page);
        var paged = page.result(result.cycles(), row -> Integer.toString(row.cycleNo()));
        return new CyclePage(paged.data(), new CycleMeta(paged.meta().requestId(), paged.meta().nextCursor(),
                paged.meta().limit(), result.asOf(), result.applicability()));
    }

    private static <T> ApiResponse<T> reply(T data, HttpServletRequest request) {
        return ApiResponse.of(data, RequestIdFilter.getRequestId(request));
    }
}
