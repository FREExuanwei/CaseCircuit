package com.casecircuit.tenant.application;

import java.util.UUID;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.identity.application.SessionPrincipal;
import com.casecircuit.permission.application.Roles;
import com.casecircuit.permission.application.Roles.Access;
import com.casecircuit.tenant.persistence.TenantMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile(PhaseTwoConfiguration.PROFILE)
public class TenantContext {
    public record Scope(UUID tenantId, SessionPrincipal principal, Access access) {}
    private final ThreadLocal<Scope> scope = new ThreadLocal<>();
    private final TenantMapper tenants;
    private final Roles roles;

    TenantContext(TenantMapper tenants, Roles roles) {
        this.tenants = tenants;
        this.roles = roles;
    }

    public void bind(UUID tenantId) {
        scope.set(resolve(tenantId, SessionPrincipal.current()));
    }

    public Scope resolve(UUID tenantId, SessionPrincipal principal) {
        UUID member = tenants.activeMember(tenantId, principal.id());
        if (member == null) throw ApiFailure.missing();
        return new Scope(tenantId, principal, roles.access(tenantId, member));
    }

    public Scope current() {
        var current = scope.get();
        if (current == null) throw ApiFailure.missing();
        return current;
    }

    public boolean has(String permission) {
        return current().access().permissionCodes().contains(permission);
    }

    public void clear() { scope.remove(); }
}
