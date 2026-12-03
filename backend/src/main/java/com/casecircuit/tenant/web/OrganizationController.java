package com.casecircuit.tenant.web;

import java.net.URI;
import java.util.Set;
import java.util.UUID;

import com.casecircuit.audit.application.AuditTrail;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.*;
import com.casecircuit.permission.application.Roles;
import com.casecircuit.permission.persistence.RoleMapper;
import com.casecircuit.tenant.application.Organizations;
import com.casecircuit.tenant.persistence.TenantMapper.Tenant;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@Profile(PhaseTwoConfiguration.PROFILE)
class OrganizationController {
    private static final String TENANT = "/tenants/{tenantId}";
    private static final String KEY = "Idempotency-Key";
    record Create(@NotBlank @Size(max = 120) String name,
                  @NotBlank @Size(max = 63) @Pattern(regexp = "[a-z0-9]+(?:-[a-z0-9]+)*") String slug,
                  @NotBlank @Size(max = 80) String reportZone) {}
    record Update(@Size(max = 120) @Pattern(regexp = "(?s).*\\S.*") String name,
                  @Size(max = 80) String reportZone) {}
    record Transfer(@NotNull UUID membershipId, @NotBlank @Size(max = 500) String reason) {}
    record Status(@NotBlank String status, @NotBlank @Size(max = 500) String reason) {}
    record Assignment(@NotNull @Size(max = 5) Set<@NotBlank @Size(max = 40) String> roleCodes,
                      @NotBlank @Size(max = 500) String reason) {}
    record Invite(@NotBlank @Email @Size(max = 254) String email) {}
    record Accept(@NotBlank @Size(max = 100) String inviteCode) {}

    private final Organizations organizations;
    private final CursorPage pages;

    OrganizationController(Organizations organizations, CursorPage pages) {
        this.organizations = organizations;
        this.pages = pages;
    }

    @GetMapping("/tenants")
    CursorPage.Result<Tenant> list(@RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, "", cursor, limit);
        return page.result(organizations.list(page), tenant -> tenant.id().toString());
    }

    @PostMapping("/tenants")
    ResponseEntity<ApiResponse<Tenant>> create(@Valid @RequestBody Create body,
            @RequestHeader(name = KEY, required = false) String key, HttpServletRequest request) {
        var tenant = organizations.create(body.slug(), body.name(), body.reportZone(), key);
        return ResponseEntity.created(URI.create("/api/v1/tenants/" + tenant.id())).body(reply(tenant, request));
    }

    @GetMapping(TENANT)
    ApiResponse<Tenant> detail(HttpServletRequest request) {
        return reply(organizations.detail(), request);
    }

    @PatchMapping(TENANT)
    ApiResponse<Tenant> update(@Valid @RequestBody Update body, HttpServletRequest request) {
        return reply(organizations.edit(body.name(), body.reportZone()), request);
    }

    @GetMapping(TENANT + "/me")
    ApiResponse<Roles.Access> access(HttpServletRequest request) {
        return reply(organizations.access(), request);
    }

    @PostMapping(TENANT + "/me/leave")
    ResponseEntity<Void> leave() {
        organizations.leave();
        return ResponseEntity.noContent().build();
    }

    @PostMapping(TENANT + "/transfer-owner")
    ApiResponse<Tenant> transfer(@Valid @RequestBody Transfer body,
            @RequestHeader(name = KEY, required = false) String key, HttpServletRequest request) {
        return reply(organizations.transfer(body.membershipId(), body.reason(), key), request);
    }

    @GetMapping(TENANT + "/members")
    CursorPage.Result<Organizations.Membership> members(@RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String status,
            @RequestParam(required = false) String role, HttpServletRequest request) {
        var page = pages.request(request, status + "\n" + role, cursor, limit);
        return page.result(organizations.members(status, role, page), member -> member.id().toString());
    }

    @PatchMapping(TENANT + "/members/{membershipId}")
    ApiResponse<Organizations.Membership> memberStatus(@PathVariable String membershipId,
            @Valid @RequestBody Status body, HttpServletRequest request) {
        return reply(organizations.memberStatus(Input.uuid(membershipId), body.status(), body.reason()), request);
    }

    @PutMapping(TENANT + "/members/{membershipId}/roles")
    ApiResponse<Organizations.Membership> assign(@PathVariable String membershipId,
            @Valid @RequestBody Assignment body, HttpServletRequest request) {
        return reply(organizations.assign(Input.uuid(membershipId), body.roleCodes(), body.reason()), request);
    }

    @GetMapping(TENANT + "/roles")
    CursorPage.Result<Roles.Role> roles(@RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, "", cursor, limit);
        return page.result(organizations.roles(page), Roles.Role::code);
    }

    @GetMapping(TENANT + "/permissions")
    CursorPage.Result<RoleMapper.Permission> permissions(@RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, "", cursor, limit);
        return page.result(organizations.permissions(page), RoleMapper.Permission::code);
    }

    @GetMapping(TENANT + "/invitations")
    CursorPage.Result<Organizations.InvitationView> invitations(@RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String status,
            HttpServletRequest request) {
        var page = pages.request(request, String.valueOf(status), cursor, limit);
        return page.result(organizations.invitations(status, page), invite -> invite.id().toString());
    }

    @PostMapping(TENANT + "/invitations")
    ResponseEntity<ApiResponse<Organizations.IssuedInvitation>> invite(@Valid @RequestBody Invite body,
            HttpServletRequest request) {
        var invite = organizations.invite(body.email());
        return ResponseEntity.created(URI.create(request.getRequestURI() + "/" + invite.id())).body(reply(invite, request));
    }

    @DeleteMapping(TENANT + "/invitations/{inviteId}")
    ResponseEntity<Void> revoke(@PathVariable String inviteId) {
        organizations.revokeInvitation(Input.uuid(inviteId));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/invitations/accept")
    ApiResponse<Organizations.Joined> accept(@Valid @RequestBody Accept body,
            @RequestHeader(name = KEY, required = false) String key, HttpServletRequest request) {
        return reply(organizations.accept(body.inviteCode(), key), request);
    }

    @GetMapping(TENANT + "/audit-logs")
    CursorPage.Result<AuditTrail.Entry> audit(@RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String action,
            @RequestParam(required = false) String targetId, HttpServletRequest request) {
        UUID target = targetId == null ? null : Input.uuid(targetId);
        var page = pages.request(request, action + "\n" + target, cursor, limit);
        return page.result(organizations.audit(action, target, page), AuditTrail::cursor);
    }

    private static <T> ApiResponse<T> reply(T value, HttpServletRequest request) {
        return ApiResponse.of(value, RequestIdFilter.getRequestId(request));
    }
}
