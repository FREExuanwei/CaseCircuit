package com.casecircuit.common.governance;

import com.casecircuit.audit.application.AuditTrail;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiResponse;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.common.web.RequestIdFilter;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.tenant.application.TenantGovernance;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/platform")
@Profile(PhaseTwoConfiguration.PROFILE)
class PlatformController {
    record Status(@NotBlank String status, @NotBlank @Size(max = 500) String reason) {}

    private final PlatformService platform;
    private final CursorPage pages;

    PlatformController(PlatformService platform, CursorPage pages) {
        this.platform = platform;
        this.pages = pages;
    }

    @GetMapping("/users")
    CursorPage.Result<IdentityService.User> users(@RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        var page = pages.request(request, String.valueOf(status), cursor, limit);
        return page.result(platform.users(status, page), user -> user.id().toString());
    }

    @PatchMapping("/users/{id}")
    ApiResponse<IdentityService.User> account(@PathVariable String id, @Valid @RequestBody Status body,
            HttpServletRequest request) {
        return ApiResponse.of(platform.accountStatus(Input.uuid(id), body.status(), body.reason()),
                RequestIdFilter.getRequestId(request));
    }

    @GetMapping("/tenants")
    CursorPage.Result<TenantGovernance.Organization> organizations(@RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        var page = pages.request(request, String.valueOf(status), cursor, limit);
        return page.result(platform.organizations(status, page), tenant -> tenant.id().toString());
    }

    @PatchMapping("/tenants/{id}")
    ApiResponse<TenantGovernance.Organization> organization(@PathVariable String id, @Valid @RequestBody Status body,
            HttpServletRequest request) {
        return ApiResponse.of(platform.organizationStatus(Input.uuid(id), body.status(), body.reason()),
                RequestIdFilter.getRequestId(request));
    }

    @GetMapping("/audit-logs")
    CursorPage.Result<AuditTrail.Entry> audit(@RequestParam(required = false) String action,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        var page = pages.request(request, String.valueOf(action), cursor, limit);
        return page.result(platform.audit(action, page), AuditTrail::cursor);
    }
}
