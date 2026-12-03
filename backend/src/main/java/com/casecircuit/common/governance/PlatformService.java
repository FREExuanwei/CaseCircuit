package com.casecircuit.common.governance;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.casecircuit.audit.application.AuditTrail;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.identity.application.SessionPrincipal;
import com.casecircuit.tenant.application.TenantGovernance;
import com.casecircuit.ticket.persistence.TicketMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class PlatformService {
    private static final Set<String> PERMISSIONS = Set.of("platform.users.read", "platform.users.manage",
            "platform.tenants.read", "platform.tenants.manage", "platform.audit.read");

    private final IdentityService identities;
    private final TenantGovernance tenants;
    private final AuditTrail audit;
    private final TicketMapper tickets;

    PlatformService(IdentityService identities, TenantGovernance tenants, AuditTrail audit, TicketMapper tickets) {
        this.identities = identities;
        this.tenants = tenants;
        this.audit = audit;
        this.tickets = tickets;
    }

    public boolean allows(String permission) {
        return PERMISSIONS.contains(permission) && identities.session(SessionPrincipal.current()).platformAdmin();
    }

    @PreAuthorize("@platformService.allows('platform.users.read')")
    public List<IdentityService.User> users(String status, CursorPage.Request page) {
        Input.state(status);
        return identities.list(status, page.afterId(), page.size());
    }

    @Transactional
    @PreAuthorize("@platformService.allows('platform.users.manage')")
    public IdentityService.User accountStatus(UUID target, String status, String reason) {
        Input.state(status);
        var principal = SessionPrincipal.current();
        if (principal.id().equals(target)) throw ApiFailure.denied();

        identities.lockGovernance();
        var accounts = identities.lockPair(principal, target);
        if (!accounts.actor().platformAdmin()) throw ApiFailure.denied();
        var account = accounts.target();
        if (account == null) throw ApiFailure.missing();
        if (status.equals("DISABLED") && (tenants.isOwner(target) || tickets.hasActiveAssignmentsForUser(target)
                || (account.platformAdmin() && account.status().equals("ACTIVE") && identities.countActiveAdmins() <= 1))) {
            throw ApiFailure.conflict("PROTECTED_ACCOUNT", "This account retains operational responsibilities.");
        }
        var result = identities.setStatus(target, status);
        audit.record(null, principal.id(), null, "ACCOUNT_STATUS_CHANGED", "USER", target, reason.strip());
        return result;
    }

    @PreAuthorize("@platformService.allows('platform.tenants.read')")
    public List<TenantGovernance.Organization> organizations(String status, CursorPage.Request page) {
        Input.state(status);
        return tenants.list(status, page);
    }

    @Transactional
    @PreAuthorize("@platformService.allows('platform.tenants.manage')")
    public TenantGovernance.Organization organizationStatus(UUID target, String status, String reason) {
        Input.state(status);
        var principal = SessionPrincipal.current();
        if (!identities.lock(principal).platformAdmin()) throw ApiFailure.denied();
        var result = tenants.setStatus(target, status);
        audit.record(null, principal.id(), null, "TENANT_STATUS_CHANGED", "TENANT", target, reason.strip());
        return result;
    }

    @PreAuthorize("@platformService.allows('platform.audit.read')")
    public List<AuditTrail.Entry> audit(String action, CursorPage.Request page) {
        return audit.list(null, action, null, page.after(), page.size());
    }
}
