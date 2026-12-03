package com.casecircuit.tenant.application;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.casecircuit.audit.application.AuditTrail;
import com.casecircuit.common.infrastructure.CommandReceipts;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.identity.application.SessionPrincipal;
import com.casecircuit.permission.application.BuiltInRole;
import com.casecircuit.permission.application.Roles;
import com.casecircuit.sla.application.SlaManagement;
import com.casecircuit.tenant.application.TenantContext.Scope;
import com.casecircuit.tenant.persistence.TenantMapper;
import com.casecircuit.tenant.persistence.TenantMapper.Invitation;
import com.casecircuit.tenant.persistence.TenantMapper.Member;
import com.casecircuit.tenant.persistence.TenantMapper.Tenant;
import com.casecircuit.ticket.persistence.TicketMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class Organizations {
    public record Membership(UUID id, UUID userId, String displayName, String status,
                             List<String> roleCodes, Instant joinedAt) {}
    public record InvitationView(UUID id, String email, String status, Instant expiresAt) {}
    public record IssuedInvitation(UUID id, String email, String status, Instant expiresAt, String inviteCode) {}
    public record Joined(Tenant tenant, Membership membership) {}
    private record Creation(String slug, String name, String zone) {}
    private record Transfer(UUID memberId, String reason) {}

    private final TenantMapper tenants;
    private final TenantContext context;
    private final Roles roles;
    private final IdentityService identities;
    private final AuditTrail audit;
    private final CommandReceipts receipts;
    private final Clock clock;
    private final TicketMapper tickets;
    private final SlaManagement sla;
    private final SecureRandom random = new SecureRandom();

    Organizations(TenantMapper tenants, TenantContext context, Roles roles, IdentityService identities,
            AuditTrail audit, CommandReceipts receipts, Clock clock, TicketMapper tickets, SlaManagement sla) {
        this.tenants = tenants;
        this.context = context;
        this.roles = roles;
        this.identities = identities;
        this.audit = audit;
        this.receipts = receipts;
        this.clock = clock;
        this.tickets = tickets;
        this.sla = sla;
    }

    public List<Tenant> list(CursorPage.Request page) {
        return tenants.forUser(SessionPrincipal.current().id(), page.afterId(), page.size());
    }

    @Transactional
    public Tenant create(String slug, String name, String zone, String key) {
        var actor = identities.lock(SessionPrincipal.current());
        var input = new Creation(slug, name.strip(), zone(zone));
        return receipts.apply(actor.id(), null, "tenant.create", key, input, Tenant.class, () -> {
            UUID tenantId = UUID.randomUUID();
            UUID memberId = UUID.randomUUID();
            var now = now();
            try {
                tenants.insertTenant(tenantId, slug, input.name(), input.zone(), now);
            } catch (DuplicateKeyException ignored) {
                throw ApiFailure.conflict("ALREADY_EXISTS", "This organization slug is already in use.");
            }
            tenants.insertMember(tenantId, memberId, actor.id(), now);
            roles.initialize(tenantId, memberId);
            tenants.updateOwner(tenantId, memberId, now);
            tenants.insertCounter(tenantId);
            sla.initialize(tenantId, input.zone());
            audit.record(tenantId, actor.id(), memberId, "TENANT_CREATED", "TENANT", tenantId, null);
            return tenants.tenant(tenantId);
        });
    }

    @PreAuthorize("@tenantContext.has('tenant.read')")
    public Tenant detail() {
        return requireTenant(tenants.tenant(context.current().tenantId()));
    }

    @PreAuthorize("@tenantContext.has('tenant.read')")
    public Roles.Access access() { return context.current().access(); }

    @Transactional
    @PreAuthorize("@tenantContext.has('tenant.manage')")
    public Tenant edit(String name, String zone) {
        Scope scope = lock("tenant.manage");
        var tenant = requireTenant(tenants.tenant(scope.tenantId()));
        tenants.updateTenant(scope.tenantId(), name == null ? tenant.name() : name.strip(),
                zone == null ? tenant.reportZone() : zone(zone), now());
        log(scope, "TENANT_UPDATED", "TENANT", scope.tenantId(), null);
        return tenants.tenant(scope.tenantId());
    }

    @PreAuthorize("@tenantContext.has('members.read')")
    public List<Membership> members(String state, String role, CursorPage.Request page) {
        Input.state(state);
        if (role != null) BuiltInRole.requested(Set.of(role));
        UUID tenant = context.current().tenantId();
        return tenants.members(tenant, state, role, page.afterId(), page.size()).stream()
                .map(member -> view(tenant, member)).toList();
    }

    @Transactional
    @PreAuthorize("@tenantContext.has('members.manage')")
    public Membership memberStatus(UUID memberId, String status, String reason) {
        Input.state(status);
        var scope = lock("members.manage");
        var member = requireMember(scope.tenantId(), memberId);
        assertCanManage(scope, memberId, roles.codes(scope.tenantId(), memberId));
        if (status.equals("DISABLED")) requireNoActiveAssignments(scope.tenantId(), memberId);
        tenants.updateMemberStatus(scope.tenantId(), memberId, status, now());
        log(scope, "MEMBER_STATUS_CHANGED", "MEMBERSHIP", memberId, reason.strip());
        return view(scope.tenantId(), requireMember(scope.tenantId(), member.id()));
    }

    @Transactional
    @PreAuthorize("@tenantContext.has('tenant.read')")
    public void leave() {
        var scope = lock("tenant.read");
        UUID member = scope.access().membershipId();
        if (scope.access().roleCodes().contains("TENANT_OWNER")) throw protectedOwner();
        requireNoActiveAssignments(scope.tenantId(), member);
        tenants.updateMemberStatus(scope.tenantId(), member, "DISABLED", now());
        log(scope, "MEMBER_LEFT", "MEMBERSHIP", member, null);
    }

    @Transactional
    @PreAuthorize("@tenantContext.has('roles.assign')")
    public Membership assign(UUID memberId, Set<String> codes, String reason) {
        var desired = BuiltInRole.requested(codes);
        var scope = lock("roles.assign");
        var member = requireMember(scope.tenantId(), memberId);
        var current = roles.codes(scope.tenantId(), member.id());
        assertCanManage(scope, memberId, current);
        if (desired.contains(BuiltInRole.TENANT_OWNER) ||
                (desired.contains(BuiltInRole.TENANT_ADMIN) && !scope.access().roleCodes().contains("TENANT_OWNER"))) {
            throw ApiFailure.denied();
        }
        if (current.contains("AGENT") && !desired.contains(BuiltInRole.AGENT)) {
            requireNoActiveAssignments(scope.tenantId(), memberId);
        }
        roles.replaceDelegated(scope.tenantId(), memberId, desired, current);
        log(scope, "MEMBER_ROLES_CHANGED", "MEMBERSHIP", memberId, reason.strip());
        return view(scope.tenantId(), member);
    }

    @Transactional
    @PreAuthorize("@tenantContext.has('tenant.owner.transfer')")
    public Tenant transfer(UUID memberId, String reason, String key) {
        var initial = context.current();
        var target = requireMember(initial.tenantId(), memberId);
        // Hold the beneficiary account lock before the tenant lock, in the same order as account governance.
        var actor = initial.principal();
        var accounts = identities.lockPair(actor, target.userId());
        if (accounts.target() == null || !accounts.target().status().equals("ACTIVE")) {
            throw ApiFailure.conflict("PROTECTED_OWNER", "Select a member with an active account.");
        }
        var scope = lockTenant("tenant.owner.transfer");
        return receipts.apply(actor.id(), scope.tenantId(), "tenant.transfer", key,
                new Transfer(memberId, reason.strip()), Tenant.class, () -> {
                    var member = requireMember(scope.tenantId(), memberId);
                    if (!member.status().equals("ACTIVE") || memberId.equals(scope.access().membershipId())) {
                        throw ApiFailure.conflict("PROTECTED_OWNER", "Select a different active member.");
                    }
                    roles.revoke(scope.tenantId(), scope.access().membershipId(), BuiltInRole.TENANT_OWNER);
                    roles.grant(scope.tenantId(), memberId, BuiltInRole.TENANT_OWNER);
                    tenants.updateOwner(scope.tenantId(), memberId, now());
                    log(scope, "TENANT_OWNER_TRANSFERRED", "MEMBERSHIP", memberId, reason.strip());
                    return tenants.tenant(scope.tenantId());
                });
    }

    @PreAuthorize("@tenantContext.has('roles.read')")
    public List<Roles.Role> roles(CursorPage.Request page) {
        return roles.list(context.current().tenantId(), page.after(), page.size());
    }

    @PreAuthorize("@tenantContext.has('roles.read')")
    public List<com.casecircuit.permission.persistence.RoleMapper.Permission> permissions(CursorPage.Request page) {
        return roles.permissions(page.after(), page.size());
    }

    @PreAuthorize("@tenantContext.has('members.manage')")
    public List<InvitationView> invitations(String status, CursorPage.Request page) {
        if (status != null && !Set.of("PENDING", "ACCEPTED", "REVOKED", "EXPIRED").contains(status)) {
            throw ApiFailure.invalid("Use a recognized invitation status.");
        }
        var time = now();
        return tenants.invitations(context.current().tenantId(), status, time, page.afterId(), page.size()).stream()
                .map(invitation -> invitationView(invitation, time)).toList();
    }

    @Transactional
    @PreAuthorize("@tenantContext.has('members.manage')")
    public IssuedInvitation invite(String address) {
        var scope = lock("members.manage");
        String email = Input.email(address);
        var now = now();
        if (tenants.countPendingInvitations(scope.tenantId(), email, now) != 0) {
            throw ApiFailure.conflict("ALREADY_EXISTS", "Revoke the pending invitation before creating another.");
        }
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        UUID id = UUID.randomUUID();
        var expires = now.plusHours(48);
        tenants.insertInvitation(scope.tenantId(), id, email, CommandReceipts.digest(code),
                scope.access().membershipId(), now, expires);
        log(scope, "INVITATION_CREATED", "INVITATION", id, null);
        return new IssuedInvitation(id, email, "PENDING", expires.toInstant(ZoneOffset.UTC), code);
    }

    @Transactional
    @PreAuthorize("@tenantContext.has('members.manage')")
    public void revokeInvitation(UUID id) {
        var scope = lock("members.manage");
        var invitation = tenants.invitation(scope.tenantId(), id);
        if (invitation == null) throw ApiFailure.missing();
        if (invitation.acceptedAt() != null) {
            throw ApiFailure.conflict("INVITATION_USED", "This invitation has already been accepted.");
        }
        if (tenants.revokeInvitation(scope.tenantId(), id, now()) != 0) {
            log(scope, "INVITATION_REVOKED", "INVITATION", id, null);
        }
    }

    @Transactional
    public Joined accept(String code, String key) {
        var actor = identities.lock(SessionPrincipal.current());
        if (!code.matches("[A-Za-z0-9_-]{43}")) throw unavailableInvitation();
        byte[] digest = CommandReceipts.digest(code);
        var candidate = tenants.findInvitation(digest);
        if (candidate == null || !candidate.email().equals(actor.email())) throw unavailableInvitation();
        UUID tenantId = candidate.tenantId();
        var tenant = tenants.lockTenant(tenantId);
        if (tenant == null || !tenant.status().equals("ACTIVE")) throw unavailableInvitation();

        var existing = tenants.memberByUser(tenantId, actor.id());
        if (existing != null && !existing.status().equals("ACTIVE")) throw unavailableInvitation();
        // The receipt fingerprints the digest and contains only the tenant and member views.
        return receipts.apply(actor.id(), tenantId, "invitation.accept", key,
                Base64.getEncoder().encodeToString(digest), Joined.class, () -> {
                    var invitation = tenants.invitation(tenantId, candidate.id());
                    var now = now();
                    if (invitation == null || !invitationView(invitation, now).status().equals("PENDING")) {
                        throw unavailableInvitation();
                    }
                    UUID memberId = existing == null ? UUID.randomUUID() : existing.id();
                    if (existing == null) {
                        tenants.insertMember(tenantId, memberId, actor.id(), now);
                        roles.grant(tenantId, memberId, BuiltInRole.REQUESTER);
                    }
                    if (tenants.acceptInvitation(tenantId, invitation.id(), memberId, now) != 1) {
                        throw unavailableInvitation();
                    }
                    audit.record(tenantId, actor.id(), memberId, "INVITATION_ACCEPTED", "INVITATION", invitation.id(), null);
                    return new Joined(tenant, view(tenantId, requireMember(tenantId, memberId)));
                });
    }

    @PreAuthorize("@tenantContext.has('audit.read')")
    public List<AuditTrail.Entry> audit(String action, UUID target, CursorPage.Request page) {
        return audit.list(context.current().tenantId(), action, target, page.after(), page.size());
    }

    private Scope lock(String permission) {
        identities.lock(context.current().principal());
        return lockTenant(permission);
    }

    private Scope lockTenant(String permission) {
        var initial = context.current();
        requireTenant(tenants.lockTenant(initial.tenantId()));
        var current = context.resolve(initial.tenantId(), initial.principal());
        current.access().require(permission);
        return current;
    }

    private static Tenant requireTenant(Tenant tenant) {
        if (tenant == null) throw ApiFailure.missing();
        return tenant;
    }

    private void requireNoActiveAssignments(UUID tenantId, UUID memberId) {
        if (tickets.hasActiveAssignments(tenantId, memberId)) {
            throw ApiFailure.conflict("ACTIVE_ASSIGNMENTS", "Transfer the member's active tickets before changing access.");
        }
    }

    private Member requireMember(UUID tenantId, UUID memberId) {
        var member = tenants.member(tenantId, memberId);
        if (member == null) throw ApiFailure.missing();
        return member;
    }

    private Membership view(UUID tenant, Member member) {
        return new Membership(member.id(), member.userId(), member.displayName(), member.status(),
                roles.codes(tenant, member.id()), member.joinedAt().toInstant(ZoneOffset.UTC));
    }

    private static void assertCanManage(Scope scope, UUID target, List<String> targetRoles) {
        if (targetRoles.contains("TENANT_OWNER")) {
            if (scope.access().membershipId().equals(target)) throw protectedOwner();
            throw ApiFailure.denied();
        }
        if (scope.access().membershipId().equals(target) ||
                (targetRoles.contains("TENANT_ADMIN") && !scope.access().roleCodes().contains("TENANT_OWNER"))) {
            throw ApiFailure.denied();
        }
    }

    private static ApiFailure protectedOwner() {
        return ApiFailure.conflict("PROTECTED_OWNER", "Transfer ownership before leaving or disabling this membership.");
    }

    private static ApiFailure unavailableInvitation() {
        return new ApiFailure(HttpStatus.NOT_FOUND, "INVITATION_NOT_AVAILABLE", "The invitation is unavailable.");
    }

    private static InvitationView invitationView(Invitation invitation, LocalDateTime now) {
        String status = "PENDING";
        if (invitation.acceptedAt() != null) status = "ACCEPTED";
        else if (invitation.revokedAt() != null) status = "REVOKED";
        else if (!invitation.expiresAt().isAfter(now)) status = "EXPIRED";
        return new InvitationView(invitation.id(), invitation.email(), status, invitation.expiresAt().toInstant(ZoneOffset.UTC));
    }

    private void log(Scope scope, String action, String type, UUID target, String reason) {
        audit.record(scope.tenantId(), scope.principal().id(), scope.access().membershipId(), action, type, target, reason);
    }

    private LocalDateTime now() { return Input.utcNow(clock); }

    private static String zone(String zone) {
        try {
            if (ZoneId.getAvailableZoneIds().contains(zone) || zone.equals("UTC")) return ZoneId.of(zone).getId();
        } catch (DateTimeException ignored) {
            // Return the same field error for unavailable zones.
        }
        throw ApiFailure.invalid("Use an IANA report time zone such as Asia/Shanghai.");
    }
}
