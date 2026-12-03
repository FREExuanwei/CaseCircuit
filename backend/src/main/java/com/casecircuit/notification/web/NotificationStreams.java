package com.casecircuit.notification.web;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.identity.application.SessionPrincipal;
import com.casecircuit.notification.application.NotificationInbox;
import com.casecircuit.notification.persistence.NotificationMapper.Stamp;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.tenant.application.TenantContext.Scope;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
@Profile(PhaseTwoConfiguration.PROFILE)
public class NotificationStreams {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationStreams.class);
    private static final int MAX_CONNECTIONS = 128;
    private static final int MAX_ACCOUNT_CONNECTIONS = 4;
    private static final long TIMEOUT_MS = 120_000L;
    private static final long RECONNECT_MS = 5_000L;

    private final ConcurrentHashMap<UUID, Subscription> subscriptions = new ConcurrentHashMap<>();
    private final NotificationInbox inbox;
    private final IdentityService identities;
    private final TenantContext tenants;

    NotificationStreams(NotificationInbox inbox, IdentityService identities, TenantContext tenants) {
        this.inbox = inbox;
        this.identities = identities;
        this.tenants = tenants;
    }

    SseEmitter open(HttpSession session) {
        if (session == null) throw new AuthenticationCredentialsNotFoundException("Authentication is required.");
        var scope = tenants.current();
        var initial = inbox.stamp(scope);
        var subscription = new Subscription(session, scope, initial);
        var id = register(subscription);
        subscription.emitter.onCompletion(() -> subscriptions.remove(id));
        subscription.emitter.onTimeout(() -> close(id, subscription));
        subscription.emitter.onError(failure -> subscriptions.remove(id));
        try {
            subscription.emitter.send(SseEmitter.event().name("ready").reconnectTime(RECONNECT_MS).data("{}"));
        } catch (IOException | IllegalStateException failure) {
            close(id, subscription);
        }
        return subscription.emitter;
    }

    private synchronized UUID register(Subscription subscription) {
        UUID actor = subscription.scope.principal().id();
        if (subscriptions.size() >= MAX_CONNECTIONS || subscriptions.values().stream()
                .filter(entry -> entry.scope.principal().id().equals(actor)).count() >= MAX_ACCOUNT_CONNECTIONS) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many notification connections are open.");
        }
        UUID id = UUID.randomUUID();
        subscriptions.put(id, subscription);
        return id;
    }

    @Scheduled(fixedDelayString = "${casecircuit.notification.stream.pulse:2s}")
    public void pulse() {
        subscriptions.forEach(this::pulse);
    }

    private void pulse(UUID id, Subscription subscription) {
        try {
            var scope = authorized(subscription);
            if (scope == null) {
                close(id, subscription);
                return;
            }
            // Durable inbox state provides reconnect compensation and works when a different instance delivered the event.
            var current = inbox.stamp(scope);
            if (!current.equals(subscription.last)) {
                subscription.emitter.send(SseEmitter.event().name("notifications-changed").data("{}"));
                subscription.last = current;
            } else {
                subscription.emitter.send(SseEmitter.event().comment("heartbeat"));
            }
        } catch (AuthenticationException | ApiFailure | IllegalStateException | IOException failure) {
            close(id, subscription);
        } catch (RuntimeException failure) {
            LOG.warn("Notification stream authorization could not be refreshed errorType={}", failure.getClass().getSimpleName());
            close(id, subscription);
        }
    }

    private Scope authorized(Subscription subscription) {
        var session = subscription.session;
        if (!session.getId().equals(subscription.sessionId)) return null;
        long idleMs = (long) session.getMaxInactiveInterval() * 1_000;
        if (idleMs > 0 && System.currentTimeMillis() - session.getLastAccessedTime() >= idleMs) return null;
        var stored = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        if (!(stored instanceof SecurityContext context) || context.getAuthentication() == null
                || !(context.getAuthentication().getPrincipal() instanceof SessionPrincipal principal)
                || !principal.equals(subscription.scope.principal())) return null;
        identities.session(principal);
        var current = tenants.resolve(subscription.scope.tenantId(), principal);
        return current.access().membershipId().equals(subscription.scope.access().membershipId()) ? current : null;
    }

    private void close(UUID id, Subscription subscription) {
        if (subscriptions.remove(id, subscription)) subscription.emitter.complete();
    }

    @PreDestroy
    void shutdown() { subscriptions.forEach(this::close); }

    private static final class Subscription {
        final HttpSession session;
        final String sessionId;
        final Scope scope;
        final SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        volatile Stamp last;

        Subscription(HttpSession session, Scope scope, Stamp last) {
            this.session = session;
            this.sessionId = session.getId();
            this.scope = scope;
            this.last = last;
        }
    }
}
