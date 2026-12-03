package com.casecircuit.tenant.application;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.tenant.persistence.TenantMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class TenantGovernance {
    public record Organization(UUID id, String slug, String name, String reportZone, String status) {}

    private final TenantMapper mapper;
    private final Clock clock;

    TenantGovernance(TenantMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    public List<Organization> list(String status, CursorPage.Request page) {
        return mapper.platformList(status, page.afterId(), page.size()).stream().map(TenantGovernance::view).toList();
    }

    public boolean isOwner(UUID user) { return mapper.countOwnerships(user) > 0; }

    public Organization setStatus(UUID tenant, String status) {
        if (mapper.lockTenant(tenant) == null) throw ApiFailure.missing();
        mapper.updateTenantStatus(tenant, status, Input.utcNow(clock));
        return view(mapper.tenant(tenant));
    }

    private static Organization view(TenantMapper.Tenant tenant) {
        return new Organization(tenant.id(), tenant.slug(), tenant.name(), tenant.reportZone(), tenant.status());
    }
}
