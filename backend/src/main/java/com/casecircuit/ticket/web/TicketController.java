package com.casecircuit.ticket.web;

import java.net.URI;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.regex.Pattern;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.ApiResponse;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.common.web.RequestIdFilter;
import com.casecircuit.ticket.application.TicketCatalog;
import com.casecircuit.ticket.application.TicketCommands;
import com.casecircuit.ticket.application.TicketQueries;
import com.casecircuit.ticket.application.TicketQueries.Filter;
import com.casecircuit.ticket.application.TicketQueries.ListScope;
import com.casecircuit.ticket.application.TicketQueries.Sort;
import com.casecircuit.ticket.application.TicketQueries.SlaRisk;
import com.casecircuit.ticket.application.TicketViews;
import com.casecircuit.ticket.domain.TicketWorkflow.Action;
import com.casecircuit.ticket.domain.TicketWorkflow.Priority;
import com.casecircuit.ticket.domain.TicketWorkflow.Status;
import com.casecircuit.ticket.domain.TicketWorkflow.Visibility;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.casecircuit.ticket.application.TicketValidation.option;
import static com.casecircuit.ticket.application.TicketValidation.text;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}")
@Profile(PhaseTwoConfiguration.PROFILE)
class TicketController {
    private static final String TICKETS = "/tickets";
    private static final String TICKET = TICKETS + "/{ticketId}";
    private static final String KEY = "Idempotency-Key";
    private static final String KEY_DESCRIPTION = "Use a unique 16–80-character key and reuse it when retrying this command.";
    private static final String MATCH_DESCRIPTION = "Strong ticket ETag returned by the ticket API, for example \"ticket-7\".";
    private static final Pattern VERSION = Pattern.compile("\"ticket-([1-9][0-9]*)\"");

    static final class DraftRequest {
        @JsonSetter(nulls = Nulls.FAIL) public String title;
        @JsonSetter(nulls = Nulls.FAIL) public String description;
        @JsonSetter(nulls = Nulls.FAIL) public String priority;
        private String categoryId;
        private boolean categorySpecified;

        @JsonSetter("categoryId")
        public void setCategoryId(String categoryId) {
            this.categoryId = categoryId;
            categorySpecified = true;
        }

        TicketCommands.Draft draft() {
            return new TicketCommands.Draft(title, description, optionalId(categoryId), option(Priority.class, priority, "priority"));
        }
    }

    record Triage(String priority, String categoryId, @NotBlank String reason) {}
    record Transition(@NotNull Action action, String reason, String waitingReason) {}
    record Assignment(@NotBlank String assigneeMembershipId, String reason) {}
    record Comment(@NotBlank String body, @NotNull Visibility visibility) {}
    record Category(@NotBlank String code, @NotBlank String name) {}
    record CategoryChange(String name, Boolean active) {}
    record AssignmentResponse(TicketViews.Assigned data, AssignmentMeta meta) {}
    record AssignmentMeta(String requestId, String ticketEtag) {}

    private final TicketQueries queries;
    private final TicketCommands commands;
    private final TicketCatalog catalog;
    private final CursorPage pages;

    TicketController(TicketQueries queries, TicketCommands commands, TicketCatalog catalog, CursorPage pages) {
        this.queries = queries;
        this.commands = commands;
        this.catalog = catalog;
        this.pages = pages;
    }

    @GetMapping(TICKETS)
    CursorPage.Result<TicketViews.Ticket> list(@RequestParam(defaultValue = "mine") ListScope scope,
            @RequestParam(required = false) String number, @RequestParam(required = false) String status,
            @RequestParam(required = false) String priority, @RequestParam(required = false) String categoryId,
            @RequestParam(required = false) String assigneeId, @RequestParam(defaultValue = "false") boolean archived,
            @RequestParam(required = false) String q, @RequestParam(required = false) String createdFrom,
            @RequestParam(required = false) String createdTo, @RequestParam(defaultValue = "updatedDesc") Sort sort,
            @RequestParam(required = false) SlaRisk slaRisk,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        var from = date(createdFrom);
        var to = date(createdTo);
        if (from != null && to != null && !from.isBefore(to)) throw ApiFailure.invalid("Select a valid creation time range.");
        var keyword = text(q, 120, "search term", false);
        var filters = new Filter(scope, number(number), option(Status.class, status, "status"),
                option(Priority.class, priority, "priority"), optionalId(categoryId), optionalId(assigneeId), archived,
                keyword != null && keyword.isEmpty() ? null : keyword, from, to, sort, slaRisk);
        var page = pages.request(request, filters.toString(), cursor, limit);
        return page.result(queries.list(filters, page), sort::cursor);
    }

    @GetMapping(TICKETS + "/summary")
    ApiResponse<TicketViews.Summary> summary(HttpServletRequest request) { return reply(queries.summary(), request); }

    @PostMapping(TICKETS)
    ResponseEntity<ApiResponse<TicketViews.Ticket>> create(@RequestBody DraftRequest body,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = KEY, required = false) String key, HttpServletRequest request) {
        var result = commands.create(body.draft(), key);
        return ResponseEntity.created(URI.create(request.getRequestURI() + "/" + result.id()))
                .eTag(tag(result.version())).body(reply(result, request));
    }

    @GetMapping(TICKET)
    ResponseEntity<ApiResponse<TicketViews.Ticket>> detail(@PathVariable String ticketId, HttpServletRequest request) {
        return ticket(queries.detail(Input.uuid(ticketId)), request);
    }

    @PatchMapping(TICKET + "/draft")
    @Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true, description = MATCH_DESCRIPTION)
    ResponseEntity<ApiResponse<TicketViews.Ticket>> editDraft(@PathVariable String ticketId, @RequestBody DraftRequest body,
            HttpServletRequest request) {
        return ticket(commands.editDraft(Input.uuid(ticketId), version(request), body.draft(), body.categorySpecified), request);
    }

    @PatchMapping(TICKET + "/triage")
    @Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true, description = MATCH_DESCRIPTION)
    ResponseEntity<ApiResponse<TicketViews.Ticket>> triage(@PathVariable String ticketId, @Valid @RequestBody Triage body,
            HttpServletRequest request) {
        return ticket(commands.triage(Input.uuid(ticketId), version(request), option(Priority.class, body.priority(), "priority"),
                optionalId(body.categoryId()), body.reason()), request);
    }

    @GetMapping(TICKET + "/actions")
    ApiResponse<TicketViews.Actions> actions(@PathVariable String ticketId, HttpServletRequest request) {
        return reply(queries.actions(Input.uuid(ticketId)), request);
    }

    @PostMapping(TICKET + "/transitions")
    @Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true, description = MATCH_DESCRIPTION)
    ResponseEntity<ApiResponse<TicketViews.Ticket>> transition(@PathVariable String ticketId,
            @Valid @RequestBody Transition body, @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = KEY, required = false) String key,
            HttpServletRequest request) {
        return ticket(commands.transition(Input.uuid(ticketId), version(request), body.action(),
                body.reason(), body.waitingReason(), key), request);
    }

    @GetMapping(TICKET + "/assignments")
    CursorPage.Result<TicketViews.Assignment> assignments(@PathVariable String ticketId,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, "", cursor, limit);
        return page.result(queries.assignments(Input.uuid(ticketId), page), item -> TicketQueries.position(item.startedAt(), item.id()));
    }

    @PostMapping(TICKET + "/assignments")
    @Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true, description = MATCH_DESCRIPTION)
    AssignmentResponse assign(@PathVariable String ticketId, @Valid @RequestBody Assignment body,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = KEY, required = false) String key, HttpServletRequest request) {
        var result = commands.assign(Input.uuid(ticketId), version(request), Input.uuid(body.assigneeMembershipId()), body.reason(), key);
        return new AssignmentResponse(result, new AssignmentMeta(RequestIdFilter.getRequestId(request), tag(result.ticketVersion())));
    }

    @GetMapping(TICKET + "/history")
    CursorPage.Result<TicketViews.History> history(@PathVariable String ticketId,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, "", cursor, limit);
        return page.result(queries.history(Input.uuid(ticketId), page), item -> TicketQueries.position(item.occurredAt(), item.id()));
    }

    @GetMapping(TICKET + "/comments")
    CursorPage.Result<TicketViews.Comment> comments(@PathVariable String ticketId,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, "", cursor, limit);
        return page.result(queries.comments(Input.uuid(ticketId), page), item -> TicketQueries.position(item.createdAt(), item.id()));
    }

    @PostMapping(TICKET + "/comments")
    ResponseEntity<ApiResponse<TicketViews.Comment>> comment(@PathVariable String ticketId, @Valid @RequestBody Comment body,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = KEY, required = false) String key, HttpServletRequest request) {
        var result = commands.comment(Input.uuid(ticketId), body.body(), body.visibility(), key);
        return ResponseEntity.created(URI.create(request.getRequestURI() + "#" + result.id())).body(reply(result, request));
    }

    @GetMapping("/assignees")
    CursorPage.Result<TicketViews.Assignee> assignees(@RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, "", cursor, limit);
        return page.result(catalog.assignees(page), item -> item.membershipId().toString());
    }

    @GetMapping("/categories")
    CursorPage.Result<TicketViews.Category> categories(@RequestParam(defaultValue = "false") boolean includeInactive,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, String.valueOf(includeInactive), cursor, limit);
        return page.result(catalog.categories(includeInactive, page), item -> item.id().toString());
    }

    @PostMapping("/categories")
    ResponseEntity<ApiResponse<TicketViews.Category>> createCategory(@Valid @RequestBody Category body, HttpServletRequest request) {
        var result = catalog.create(body.code(), body.name());
        return ResponseEntity.created(URI.create(request.getRequestURI() + "/" + result.id())).body(reply(result, request));
    }

    @PatchMapping("/categories/{categoryId}")
    ApiResponse<TicketViews.Category> editCategory(@PathVariable String categoryId, @RequestBody CategoryChange body,
            HttpServletRequest request) {
        return reply(catalog.edit(Input.uuid(categoryId), body.name(), body.active()), request);
    }

    private static String tag(long version) { return "\"ticket-" + version + "\""; }

    private static long version(HttpServletRequest request) {
        var headers = request.getHeaders(HttpHeaders.IF_MATCH);
        if (!headers.hasMoreElements()) {
            throw new ApiFailure(HttpStatus.PRECONDITION_REQUIRED, "PRECONDITION_REQUIRED", "Provide the current ticket ETag.");
        }
        var match = VERSION.matcher(headers.nextElement().strip());
        if (!headers.hasMoreElements() && match.matches()) {
            try {
                return Long.parseLong(match.group(1));
            } catch (NumberFormatException ignored) {
                // Ticket versions are positive signed long values.
            }
        }
        throw new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_IF_MATCH", "Provide exactly one strong ticket ETag.");
    }

    private static Long number(String raw) {
        if (raw == null) return null;
        if (raw.matches("CC-[0-9]{6,19}")) {
            try {
                long number = Long.parseLong(raw.substring(3));
                if (number > 0) return number;
            } catch (NumberFormatException ignored) {
                // Ticket numbers are positive signed long values.
            }
        }
        throw ApiFailure.invalid("Provide a ticket number such as CC-000001.");
    }

    private static LocalDateTime date(String value) {
        if (value == null) return null;
        try {
            var date = value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") ? LocalDate.parse(value).atStartOfDay()
                    : LocalDateTime.ofInstant(Instant.parse(value), ZoneOffset.UTC);
            if (date.getYear() >= 1000 && date.getYear() <= 9999) return date;
        } catch (DateTimeException ignored) {
            // Date filters support UTC dates and instants.
        }
        throw ApiFailure.invalid("Provide a creation date or an RFC 3339 timestamp.");
    }

    private static UUID optionalId(String value) { return value == null ? null : Input.uuid(value); }

    private static <T> ApiResponse<T> reply(T value, HttpServletRequest request) {
        return ApiResponse.of(value, RequestIdFilter.getRequestId(request));
    }

    private static ResponseEntity<ApiResponse<TicketViews.Ticket>> ticket(TicketViews.Ticket data, HttpServletRequest request) {
        return ResponseEntity.ok().eTag(tag(data.version())).body(reply(data, request));
    }
}
