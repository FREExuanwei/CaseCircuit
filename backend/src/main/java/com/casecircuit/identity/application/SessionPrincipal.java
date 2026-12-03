package com.casecircuit.identity.application;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;

public record SessionPrincipal(UUID id, long sessionVersion, Instant issuedAt) implements Serializable {
    public static SessionPrincipal current() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof SessionPrincipal principal) {
            return principal;
        }
        throw new AuthenticationCredentialsNotFoundException("Authentication is required.");
    }
}
