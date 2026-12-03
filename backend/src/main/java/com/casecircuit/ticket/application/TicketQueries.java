package com.casecircuit.ticket.application;

import java.time.Instant;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.tenant.application.TenantContext.Scope;
import com.casecircuit.ticket.domain.TicketWorkflow.Action;
import com.casecircuit.ticket.domain.TicketWorkflow.Priority;
import com.casecircuit.ticket.domain.TicketWorkflow.Status;
import com.casecircuit.ticket.domain.TicketWorkflow.Visibility;
import com.casecircuit.ticket.persistence.TicketMapper;
import com.casecircuit.ticket.persistence.TicketMapper.Query;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class TicketQueries {
    public enum ListScope {
        mine("ticket.read.self"), assigned("ticket.read.assigned"), queue("ticket.read.tenant");

        private final String permission;
        ListScope(String permission) { this.permission = permission; }

        boolean available(Scope scope) {
            return scope.access().permissionCodes().contains(permission)
                    && (this != assigned || scope.access().roleCodes().contains("AGENT"));
        }
    }

    public enum Sort {
        updatedDesc("updatedAtDesc", false), updatedAsc("updatedAtAsc", false),
        createdDesc("createdAtDesc", true), createdAsc("createdAtAsc", true), slaDueAsc("slaDueAsc", false);

        private final String columnOrder;
        private final boolean created;
        Sort(String columnOrder, boolean created) {
            this.columnOrder = columnOrder;
            this.created = created;
        }

        public String cursor(TicketViews.Ticket ticket) {
            var time = this == slaDueAsc ? (ticket.slaDueAt() == null ? UNDATED : ticket.slaDueAt())
                    : (created ? ticket.createdAt() : ticket.updatedAt());
            return position(time, ticket.id());
        }
    }

    private static final Instant UNDATED = Instant.parse("9999-12-31T23:59:59Z");
    public enum SlaRisk { AT_RISK, BREACHED, ON_TRACK, PAUSED, NOT_APPLICABLE }

    public record Filter(ListScope scope, Long number, Status status, Priority priority, UUID categoryId, UUID assigneeId,
                         boolean archived, String keyword, LocalDateTime createdFrom, LocalDateTime createdTo,
                         Sort sort, SlaRisk slaRisk) {}

    private record Position(LocalDateTime time, UUID id) {
        static Position after(CursorPage.Request page) {
            if (page.after() == null) return new Position(null, null);
            var parts = page.after().split("/", 2);
            return new Position(LocalDateTime.ofInstant(Instant.parse(parts[0]), ZoneOffset.UTC), UUID.fromString(parts[1]));
        }
    }

    private final TicketMapper tickets;
    private final TenantContext context;
    private final Clock clock;

    TicketQueries(TicketMapper tickets, TenantContext context, Clock clock) {
        this.tickets = tickets;
        this.context = context;
        this.clock = clock;
    }

    public List<TicketViews.Ticket> list(Filter filter, CursorPage.Request page) {
        var scope = context.current();
        TicketAccess.require(filter.scope().available(scope));
        boolean canReadSla = scope.access().permissionCodes().contains("sla.read");
        if (filter.slaRisk() != null || filter.sort() == Sort.slaDueAsc) TicketAccess.require(canReadSla);
        var asOf = canReadSla ? Input.utcNow(clock) : null;
        var after = Position.after(page);
        var query = new Query(scope.tenantId(), scope.access().membershipId(), filter.scope().name(), filter.number(),
                name(filter.status()), name(filter.priority()), filter.categoryId(), filter.assigneeId(), filter.archived(),
                filter.keyword(), filter.createdFrom(), filter.createdTo(), filter.sort().columnOrder, after.time(), after.id(),
                page.size(), false, Set.of(), name(filter.slaRisk()), asOf);
        return tickets.list(query).stream().map(row -> TicketViews.ticket(row, true, asOf)).toList();
    }

    public TicketViews.Summary summary() {
        var scope = context.current();
        var asOf = Input.utcNow(clock);
        return new TicketViews.Summary(
                count(scope, ListScope.mine, false, Set.of("DRAFT", "SUBMITTED", "ASSIGNED", "IN_PROGRESS", "PENDING", "RESOLVED", "REOPENED"), null, null),
                count(scope, ListScope.mine, true, Set.of(), null, null),
                count(scope, ListScope.assigned, false, Set.of("ASSIGNED", "IN_PROGRESS", "PENDING"), null, null),
                count(scope, ListScope.queue, false, Set.of("SUBMITTED", "REOPENED"), null, null),
                count(scope, ListScope.mine, false, Set.of(), SlaRisk.AT_RISK, asOf),
                count(scope, ListScope.mine, false, Set.of(), SlaRisk.BREACHED, asOf),
                count(scope, ListScope.assigned, false, Set.of(), SlaRisk.AT_RISK, asOf),
                count(scope, ListScope.assigned, false, Set.of(), SlaRisk.BREACHED, asOf),
                count(scope, ListScope.queue, false, Set.of(), SlaRisk.AT_RISK, asOf),
                count(scope, ListScope.queue, false, Set.of(), SlaRisk.BREACHED, asOf));
    }

    private Long count(Scope scope, ListScope listScope, boolean submittedOnly, Set<String> statuses,
                       SlaRisk risk, LocalDateTime asOf) {
        if (!listScope.available(scope)) return null;
        if (risk != null && !scope.access().permissionCodes().contains("sla.read")) return null;
        return tickets.count(new Query(scope.tenantId(), scope.access().membershipId(), listScope.name(), null,
                null, null, null, null, false, null, null, null, Sort.updatedDesc.columnOrder, null, null, 0,
                submittedOnly, statuses, name(risk), asOf));
    }

    public TicketViews.Ticket detail(UUID id) { return TicketViews.ticket(access(id).ticket(), false); }

    public TicketViews.Actions actions(UUID id) {
        var access = access(id);
        var ticket = access.ticket();
        var now = Input.utcNow(clock);
        var actions = Arrays.stream(Action.values()).filter(action -> action != Action.ASSIGN)
                .filter(access::transitionActor).filter(action -> access.transitionAllowed(action, now)).toList();
        boolean commentsOpen = access.commentsOpen();
        return new TicketViews.Actions(actions, access.assigns() && access.assignmentOpen(), ticket.version(),
                commentsOpen && access.commentActor(Visibility.PUBLIC), commentsOpen && access.commentActor(Visibility.INTERNAL),
                access.editsDraft() && access.status() == Status.DRAFT && ticket.archivedAt() == null,
                access.triages() && access.triageOpen(), ticket.requesterDisplayName(), ticket.assigneeDisplayName(), ticket.categoryName(),
                AttachmentGate.allowed(access, Visibility.PUBLIC), AttachmentGate.allowed(access, Visibility.INTERNAL));
    }

    public List<TicketViews.Assignment> assignments(UUID id, CursorPage.Request page) {
        var access = access(id);
        var after = Position.after(page);
        return tickets.assignments(access.scope().tenantId(), id, access.commentActor(Visibility.INTERNAL),
                after.time(), after.id(), page.size()).stream().map(TicketViews::assignment).toList();
    }

    public List<TicketViews.History> history(UUID id, CursorPage.Request page) {
        var access = access(id);
        var after = Position.after(page);
        return tickets.history(access.scope().tenantId(), id, access.commentActor(Visibility.INTERNAL),
                after.time(), after.id(), page.size()).stream().map(TicketViews::history).toList();
    }

    public List<TicketViews.Comment> comments(UUID id, CursorPage.Request page) {
        var access = access(id);
        var after = Position.after(page);
        return tickets.comments(access.scope().tenantId(), id, access.commentActor(Visibility.INTERNAL),
                after.time(), after.id(), page.size()).stream().map(TicketViews::comment).toList();
    }

    private TicketAccess access(UUID id) {
        var scope = context.current();
        return TicketAccess.visible(scope, tickets.find(scope.tenantId(), id));
    }

    public static String position(Instant timestamp, UUID id) { return timestamp + "/" + id; }

    private static String name(Enum<?> value) { return value == null ? null : value.name(); }
}
