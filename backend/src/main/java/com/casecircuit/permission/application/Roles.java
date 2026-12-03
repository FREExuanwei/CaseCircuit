package com.casecircuit.permission.application;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.permission.persistence.RoleMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class Roles {
    public record Access(UUID membershipId, Set<String> roleCodes, Set<String> permissionCodes) {
        public void require(String permission) {
            if (!permissionCodes.contains(permission)) throw ApiFailure.denied();
        }
    }
    public record Role(String code, String name, List<String> permissionCodes) {}

    private final RoleMapper mapper;
    private final Clock clock;

    Roles(RoleMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    public void initialize(UUID tenantId, UUID ownerId) {
        var now = Input.utcNow(clock);
        for (var role : BuiltInRole.values()) {
            UUID id = UUID.randomUUID();
            mapper.insert(tenantId, id, role.name(), role.displayName(), now);
            role.permissions().stream().sorted().forEach(permission -> mapper.insertPermission(tenantId, id, permission));
        }
        grant(tenantId, ownerId, BuiltInRole.REQUESTER);
        grant(tenantId, ownerId, BuiltInRole.TENANT_OWNER);
    }

    public Access access(UUID tenantId, UUID memberId) {
        var codes = new TreeSet<String>();
        var permissions = new TreeSet<String>();
        mapper.memberPermissions(tenantId, memberId).forEach(binding -> {
            codes.add(binding.roleCode());
            permissions.add(binding.permissionCode());
        });
        return new Access(memberId, codes, permissions);
    }

    public List<String> codes(UUID tenantId, UUID memberId) {
        return mapper.memberCodes(tenantId, memberId);
    }

    public List<Role> list(UUID tenantId, String after, int size) {
        return mapper.roles(tenantId, after, size).stream().map(role ->
                new Role(role.code(), role.name(), mapper.rolePermissions(tenantId, role.id()))).toList();
    }

    public List<RoleMapper.Permission> permissions(String after, int size) { return mapper.permissions(after, size); }

    public void grant(UUID tenantId, UUID member, BuiltInRole role) {
        if (mapper.grant(tenantId, member, role.name(), Input.utcNow(clock)) != 1) {
            throw new IllegalStateException("Required organization role is missing.");
        }
    }

    public void revoke(UUID tenantId, UUID member, BuiltInRole role) {
        mapper.revoke(tenantId, member, role.name());
    }

    public void replaceDelegated(UUID tenantId, UUID member, Set<BuiltInRole> desired, List<String> current) {
        for (var role : List.of(BuiltInRole.TENANT_ADMIN, BuiltInRole.DISPATCHER, BuiltInRole.AGENT)) {
            boolean hadRole = current.contains(role.name());
            if (desired.contains(role) && !hadRole) grant(tenantId, member, role);
            if (!desired.contains(role) && hadRole) revoke(tenantId, member, role);
        }
    }
}
