package com.casecircuit.identity.web;

import java.net.URI;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiResponse;
import com.casecircuit.common.web.RequestIdFilter;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.identity.application.IdentityService.User;
import com.casecircuit.identity.application.SessionPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@Profile(PhaseTwoConfiguration.PROFILE)
class IdentityController {
    record Registration(@NotBlank @Email @Size(max = 254) String email,
                        @NotNull @Size(max = 256) String password,
                        @NotBlank @Size(max = 100) String displayName) {}
    record Credentials(@NotBlank @Email @Size(max = 254) String email, @NotNull @Size(max = 256) String password) {}
    record ProfileUpdate(@NotBlank @Size(max = 100) String displayName) {}
    record PasswordUpdate(@NotNull @Size(max = 256) String currentPassword,
                          @NotNull @Size(max = 256) String newPassword) {}
    record CsrfView(String headerName, String token) {}
    record RegistrationPolicy(boolean enabled) {}

    private final IdentityService identities;
    private final CsrfTokenRepository csrfTokens;
    private final SecurityContextRepository contexts;
    private final SecurityContextLogoutHandler logout = new SecurityContextLogoutHandler();

    IdentityController(IdentityService identities, CsrfTokenRepository csrfTokens, SecurityContextRepository contexts) {
        this.identities = identities;
        this.csrfTokens = csrfTokens;
        this.contexts = contexts;
        this.logout.setSecurityContextRepository(contexts);
    }

    @GetMapping("/auth/csrf")
    ApiResponse<CsrfView> csrf(CsrfToken token, HttpServletRequest request) {
        return reply(new CsrfView(token.getHeaderName(), token.getToken()), request);
    }

    @GetMapping("/auth/registration")
    ApiResponse<RegistrationPolicy> registration(HttpServletRequest request) {
        return reply(new RegistrationPolicy(identities.registrationEnabled()), request);
    }

    @PostMapping("/auth/register")
    ResponseEntity<ApiResponse<User>> register(@Valid @RequestBody Registration body, HttpServletRequest request) {
        var user = identities.register(body.email(), body.password(), body.displayName(), request.getRemoteAddr());
        return ResponseEntity.created(URI.create("/api/v1/users/me")).body(reply(user, request));
    }

    @PostMapping("/auth/login")
    ApiResponse<User> login(@Valid @RequestBody Credentials body, HttpServletRequest request, HttpServletResponse response) {
        var login = identities.login(body.email(), body.password(), request.getRemoteAddr());
        request.getSession(true);
        request.changeSessionId();
        csrfTokens.saveToken(null, request, response);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(login.principal(), null, java.util.List.of()));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return reply(login.user(), request);
    }

    @PostMapping("/auth/logout")
    ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        logout.logout(request, response, SecurityContextHolder.getContext().getAuthentication());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/auth/session")
    ApiResponse<IdentityService.SessionView> session(HttpServletRequest request) {
        return reply(identities.session(SessionPrincipal.current()), request);
    }

    @GetMapping("/users/me")
    ApiResponse<User> profile(HttpServletRequest request) {
        return reply(identities.session(SessionPrincipal.current()).user(), request);
    }

    @PatchMapping("/users/me")
    ApiResponse<User> update(@Valid @RequestBody ProfileUpdate body, HttpServletRequest request) {
        return reply(identities.updateProfile(SessionPrincipal.current(), body.displayName()), request);
    }

    @PostMapping("/users/me/change-password")
    ResponseEntity<Void> password(@Valid @RequestBody PasswordUpdate body,
            HttpServletRequest request, HttpServletResponse response) {
        identities.changePassword(SessionPrincipal.current(), body.currentPassword(), body.newPassword());
        return logout(request, response);
    }

    private static <T> ApiResponse<T> reply(T data, HttpServletRequest request) {
        return ApiResponse.of(data, RequestIdFilter.getRequestId(request));
    }
}
