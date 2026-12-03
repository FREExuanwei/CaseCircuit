package com.casecircuit.ticket.application;

import java.util.UUID;

import com.casecircuit.audit.application.AuditTrail;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.tenant.application.TenantContext.Scope;
import com.casecircuit.tenant.persistence.TenantMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile(PhaseTwoConfiguration.PROFILE)
class TicketWriteContext {
    record AssignmentScope(Scope scope, boolean activeCandidateAccount) {}

    private final TenantContext context;
    private final TenantMapper tenants;
    private final IdentityService identities;
    private final AuditTrail audit;

    TicketWriteContext(TenantContext context, TenantMapper tenants, IdentityService identities, AuditTrail audit) {
        this.context = context;
        this.tenants = tenants;
        this.identities = identities;
        this.audit = audit;
    }

    Scope lock() {
        var scope = context.current();
        identities.lock(scope.principal());
        return lockTenant(scope);
    }

    AssignmentScope lockAssignment(UUID candidateId) {
        var scope = context.current();
        var candidate = tenants.member(scope.tenantId(), candidateId);
        if (candidate == null) {
            identities.lock(scope.principal());
            return new AssignmentScope(lockTenant(scope), false);
        }
        var accounts = identities.lockPair(scope.principal(), candidate.userId());
        boolean activeCandidate = accounts.target() != null && accounts.target().status().equals("ACTIVE");
        return new AssignmentScope(lockTenant(scope), activeCandidate);
    }

    private Scope lockTenant(Scope initial) {
        // Governance also takes the tenant lock before changing membership, roles, or tenant status.
        if (tenants.lockTenant(initial.tenantId()) == null) throw ApiFailure.missing();
        return context.resolve(initial.tenantId(), initial.principal());
    }

    void audit(Scope scope, String action, String type, UUID targetId) {
        audit.record(scope.tenantId(), scope.principal().id(), scope.access().membershipId(), action, type, targetId, null);
    }

    String displayName(Scope scope) {
        return tenants.member(scope.tenantId(), scope.access().membershipId()).displayName();
    }
}
