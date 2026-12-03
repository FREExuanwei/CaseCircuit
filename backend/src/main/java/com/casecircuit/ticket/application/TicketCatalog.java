package com.casecircuit.ticket.application;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.ticket.persistence.TicketMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.casecircuit.ticket.application.TicketValidation.required;
import static com.casecircuit.ticket.application.TicketValidation.text;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class TicketCatalog {
    private final TicketMapper tickets;
    private final TenantContext context;
    private final TicketWriteContext writes;
    private final Clock clock;

    TicketCatalog(TicketMapper tickets, TenantContext context, TicketWriteContext writes, Clock clock) {
        this.tickets = tickets;
        this.context = context;
        this.writes = writes;
        this.clock = clock;
    }

    public List<TicketViews.Assignee> assignees(CursorPage.Request page) {
        var scope = context.current();
        scope.access().require("ticket.assignee.read");
        return tickets.assignees(scope.tenantId(), page.afterId(), page.size()).stream()
                .map(row -> new TicketViews.Assignee(row.membershipId(), row.displayName())).toList();
    }

    public List<TicketViews.Category> categories(boolean includeInactive, CursorPage.Request page) {
        var scope = context.current();
        scope.access().require("category.read");
        if (includeInactive) scope.access().require("category.manage");
        return tickets.categories(scope.tenantId(), includeInactive, page.afterId(), page.size()).stream()
                .map(TicketViews::category).toList();
    }

    @Transactional
    public TicketViews.Category create(String code, String name) {
        var scope = writes.lock();
        scope.access().require("category.manage");
        var normalizedCode = code == null ? "" : code.strip();
        if (!normalizedCode.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,49}")) {
            throw ApiFailure.invalid("Provide a category code of 1 to 50 letters, digits, hyphens or underscores.");
        }
        var now = Input.utcNow(clock);
        var category = new TicketMapper.Category(UUID.randomUUID(), normalizedCode.toUpperCase(Locale.ROOT),
                categoryName(name), true, now, now);
        try {
            tickets.insertCategory(scope.tenantId(), category);
        } catch (DuplicateKeyException ignored) {
            throw ApiFailure.conflict("ALREADY_EXISTS", "This organization already has a category with that code.");
        }
        writes.audit(scope, "TICKET_CATEGORY_CREATED", "TICKET_CATEGORY", category.id());
        return TicketViews.category(category);
    }

    @Transactional
    public TicketViews.Category edit(UUID id, String name, Boolean active) {
        var scope = writes.lock();
        scope.access().require("category.manage");
        var current = tickets.lockCategory(scope.tenantId(), id);
        if (current == null) throw ApiFailure.missing();
        var updatedName = name == null ? current.name() : categoryName(name);
        var updatedActive = active == null ? current.active() : active;
        if (updatedName.equals(current.name()) && updatedActive == current.active()) return TicketViews.category(current);

        var updated = new TicketMapper.Category(id, current.code(), updatedName, updatedActive,
                current.createdAt(), Input.utcNow(clock));
        if (tickets.updateCategory(scope.tenantId(), updated) != 1) throw ApiFailure.missing();
        writes.audit(scope, "TICKET_CATEGORY_UPDATED", "TICKET_CATEGORY", updated.id());
        return TicketViews.category(updated);
    }

    private static String categoryName(String name) { return required(text(name, 100, "category name", false), "a category name"); }
}
