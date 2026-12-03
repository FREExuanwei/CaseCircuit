package com.casecircuit.notification.application;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.notification.domain.NotificationType;
import com.casecircuit.notification.persistence.NotificationMapper;
import com.casecircuit.ticket.domain.TicketWorkflow.Action;
import com.casecircuit.ticket.domain.TicketWorkflow.Visibility;
import com.casecircuit.ticket.persistence.TicketMapper.Ticket;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
@Transactional(propagation = Propagation.MANDATORY)
public class NotificationEvents {
    private static final int RECIPIENTS_PER_EVENT = 500;

    private final NotificationMapper mapper;
    private final JsonMapper json;
    private final Clock clock;

    NotificationEvents(NotificationMapper mapper, JsonMapper json, Clock clock) {
        this.mapper = mapper;
        this.json = json;
        this.clock = clock;
    }

    public void transition(UUID tenant, Ticket ticket, Action action, UUID actor) {
        if (ticket.number() == null || action == Action.ASSIGN) return;
        var type = switch (action) {
            case SUBMIT -> NotificationType.TICKET_SUBMITTED;
            case START -> NotificationType.TICKET_STARTED;
            case WAIT -> NotificationType.TICKET_WAITING;
            case RESUME -> NotificationType.TICKET_RESUMED;
            case RESOLVE -> NotificationType.TICKET_RESOLVED;
            case CLOSE -> NotificationType.TICKET_CLOSED;
            case CANCEL -> NotificationType.TICKET_CANCELLED;
            case REOPEN -> NotificationType.TICKET_REOPENED;
            case ASSIGN -> throw new IllegalArgumentException("Assignment uses its own event.");
        };
        var targets = new LinkedHashSet<UUID>();
        if (action != Action.SUBMIT) {
            targets.add(ticket.requesterMembershipId());
            targets.add(ticket.assigneeMembershipId());
        }
        if (action == Action.SUBMIT || action == Action.REOPEN) targets.addAll(mapper.dispatchers(tenant, false));
        versioned(tenant, ticket, type, actor, targets);
    }

    public void assignment(UUID tenant, Ticket ticket, UUID actor, boolean transfer) {
        var targets = new LinkedHashSet<UUID>();
        targets.add(ticket.requesterMembershipId());
        targets.add(ticket.assigneeMembershipId());
        versioned(tenant, ticket, transfer ? NotificationType.TICKET_TRANSFERRED : NotificationType.TICKET_ASSIGNED, actor, targets);
    }

    public void comment(UUID tenant, Ticket ticket, UUID commentId, UUID actor, Visibility visibility) {
        boolean internal = visibility == Visibility.INTERNAL;
        var targets = new LinkedHashSet<UUID>();
        if (!internal) targets.add(ticket.requesterMembershipId());
        targets.add(ticket.assigneeMembershipId());
        if (ticket.assigneeMembershipId() == null) targets.addAll(mapper.dispatchers(tenant, internal));
        targets.remove(actor);
        enqueue(tenant, UUID.randomUUID(), ticket.id(), "comment:" + commentId,
                internal ? NotificationType.INTERNAL_COMMENT : NotificationType.PUBLIC_COMMENT,
                visibility, targets, Map.of(), Input.utcNow(clock));
    }

    public void sla(UUID tenant, UUID eventId, UUID ticketId, String key, NotificationType type,
            Collection<UUID> targets, Map<String, Object> details, LocalDateTime now) {
        enqueue(tenant, eventId, ticketId, key, type, Visibility.INTERNAL, targets, details, now);
    }

    private void versioned(UUID tenant, Ticket ticket, NotificationType type, UUID actor, Collection<UUID> targets) {
        targets.remove(actor);
        var key = "ticket:" + ticket.id() + ":" + ticket.version() + ":" + type.name();
        enqueue(tenant, UUID.randomUUID(), ticket.id(), key, type, Visibility.PUBLIC, targets, Map.of(), Input.utcNow(clock));
    }

    private void enqueue(UUID tenant, UUID eventId, UUID ticketId, String key, NotificationType type, Visibility visibility,
            Collection<UUID> targets, Map<String, Object> details, LocalDateTime now) {
        var recipients = targets.stream().filter(Objects::nonNull).distinct().sorted().toList();
        int from = 0;
        do {
            int until = Math.min(from + RECIPIENTS_PER_EVENT, recipients.size());
            UUID id = from == 0 ? eventId : UUID.randomUUID();
            String eventKey = from == 0 ? key : key + ":part:" + from / RECIPIENTS_PER_EVENT;
            var payload = new HashMap<>(details);
            payload.put("recipientMembershipIds", recipients.subList(from, until));
            mapper.enqueue(new NotificationMapper.Outbox(id, tenant, ticketId, eventKey, type.name(), visibility.name(),
                    json.writeValueAsString(payload), now, now));
            from = until;
        } while (from < recipients.size());
    }
}
