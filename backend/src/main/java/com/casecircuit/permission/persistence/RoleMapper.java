package com.casecircuit.permission.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface RoleMapper {
    record RoleRow(UUID id, String code, String name) {}
    record Permission(String code, String description) {}
    record BoundPermission(String roleCode, String permissionCode) {}

    void insert(UUID tenantId, UUID id, String code, String name, LocalDateTime now);
    void insertPermission(UUID tenantId, UUID roleId, String permission);
    int grant(UUID tenantId, UUID memberId, String roleCode, LocalDateTime now);
    int revoke(UUID tenantId, UUID memberId, String roleCode);
    List<String> memberCodes(UUID tenantId, UUID memberId);
    List<BoundPermission> memberPermissions(UUID tenantId, UUID memberId);
    List<RoleRow> roles(UUID tenantId, String after, int limit);
    List<String> rolePermissions(UUID tenantId, UUID roleId);
    List<Permission> permissions(String after, int limit);
}
