package com.casecircuit.tenant.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TenantMapper {
    record Tenant(UUID id, String slug, String name, String reportZone, String status, UUID ownerMembershipId) {}
    record Member(UUID id, UUID userId, String displayName, String status, LocalDateTime joinedAt) {}
    record Invitation(UUID id, UUID tenantId, String email, LocalDateTime expiresAt, LocalDateTime acceptedAt,
                      LocalDateTime revokedAt) {}

    Tenant tenant(UUID tenantId);
    Tenant lockTenant(UUID tenantId);
    List<Tenant> forUser(UUID user, UUID after, int size);
    List<Tenant> platformList(String status, UUID after, int size);
    UUID activeMember(UUID tenantId, UUID user);
    int countOwnerships(UUID user);
    Member member(UUID tenantId, UUID id);
    Member memberByUser(UUID tenantId, UUID user);
    List<Member> members(UUID tenantId, String status, String role, UUID after, int size);
    void insertTenant(UUID tenantId, String slug, String name, String zone, LocalDateTime now);
    void insertCounter(UUID tenantId);
    void updateTenant(UUID tenantId, String name, String zone, LocalDateTime now);
    void updateOwner(UUID tenantId, UUID member, LocalDateTime now);
    void updateTenantStatus(UUID tenantId, String status, LocalDateTime now);
    void insertMember(UUID tenantId, UUID id, UUID user, LocalDateTime now);
    void updateMemberStatus(UUID tenantId, UUID id, String status, LocalDateTime now);

    Invitation findInvitation(byte[] digest);
    Invitation invitation(UUID tenantId, UUID id);
    List<Invitation> invitations(UUID tenantId, String status, LocalDateTime now, UUID after, int size);
    int countPendingInvitations(UUID tenantId, String email, LocalDateTime now);
    void insertInvitation(UUID tenantId, UUID id, String email, byte[] digest, UUID actor, LocalDateTime now,
                          LocalDateTime expires);
    int revokeInvitation(UUID tenantId, UUID id, LocalDateTime now);
    int acceptInvitation(UUID tenantId, UUID id, UUID member, LocalDateTime now);
}
