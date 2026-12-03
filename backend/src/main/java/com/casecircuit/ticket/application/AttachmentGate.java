package com.casecircuit.ticket.application;

import java.util.UUID;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.ticket.domain.TicketWorkflow.Status;
import com.casecircuit.ticket.domain.TicketWorkflow.Visibility;
import com.casecircuit.ticket.persistence.TicketMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class AttachmentGate {
    public record Scope(UUID tenantId, UUID ticketId, UUID membershipId, UUID userId, boolean readInternal,
                        boolean manages, boolean canWritePublic, boolean canWriteInternal, boolean draft) {}

    private final TenantContext context;
    private final TicketWriteContext writes;
    private final TicketMapper tickets;

    AttachmentGate(TenantContext context, TicketWriteContext writes, TicketMapper tickets) {
        this.context = context;
        this.writes = writes;
        this.tickets = tickets;
    }

    public Scope read(UUID ticketId) {
        var scope = context.current();
        var access = TicketAccess.visible(scope, tickets.find(scope.tenantId(), ticketId));
        scope.access().require("ticket.attachment.read");
        return view(access);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Scope write(UUID ticketId, Visibility visibility) {
        var scope = writes.lock();
        var access = TicketAccess.visible(scope, tickets.lock(scope.tenantId(), ticketId));
        scope.access().require("ticket.attachment.write");
        if (visibility == Visibility.INTERNAL && !access.commentActor(Visibility.INTERNAL)) throw ApiFailure.denied();
        if (!allowed(access, visibility)) {
            throw ApiFailure.conflict("ATTACHMENT_STATE_CONFLICT", "Attachments cannot be changed in this ticket state.");
        }
        return view(access);
    }

    static boolean allowed(TicketAccess access, Visibility visibility) {
        if (!access.scope().access().permissionCodes().contains("ticket.attachment.write")) return false;
        if (access.status() == Status.DRAFT) {
            return visibility == Visibility.PUBLIC && access.owns() && access.ticket().archivedAt() == null;
        }
        return access.commentsOpen() && (visibility == Visibility.PUBLIC || access.commentActor(Visibility.INTERNAL));
    }

    private static Scope view(TicketAccess access) {
        var scope = access.scope();
        return new Scope(scope.tenantId(), access.ticket().id(), scope.access().membershipId(), scope.principal().id(),
                access.commentActor(Visibility.INTERNAL), access.assigns(), allowed(access, Visibility.PUBLIC),
                allowed(access, Visibility.INTERNAL), access.status() == Status.DRAFT);
    }
}
