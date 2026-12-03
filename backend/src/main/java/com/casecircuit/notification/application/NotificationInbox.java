package com.casecircuit.notification.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.notification.domain.NotificationType;
import com.casecircuit.notification.persistence.NotificationMapper;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.tenant.application.TenantContext.Scope;
import com.casecircuit.tenant.persistence.TenantMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class NotificationInbox {
    public record Item(UUID id, UUID ticketId, NotificationType type, String title, String summary,
                       Instant createdAt, Instant readAt) {}

    private static final String PERMISSION = "notification.self";
    private final NotificationMapper mapper;
    private final TenantContext context;
    private final TenantMapper tenants;
    private final IdentityService identities;
    private final Clock clock;

    NotificationInbox(NotificationMapper mapper, TenantContext context, TenantMapper tenants, IdentityService identities, Clock clock) {
        this.mapper = mapper;
        this.context = context;
        this.tenants = tenants;
        this.identities = identities;
        this.clock = clock;
    }

    public List<Item> list(Boolean unread, NotificationType type, CursorPage.Request page) {
        var scope = current();
        LocalDateTime afterAt = null;
        UUID afterId = null;
        if (page.after() != null) {
            var key = page.after().split("/", 2);
            afterAt = LocalDateTime.ofInstant(Instant.parse(key[0]), ZoneOffset.UTC);
            afterId = UUID.fromString(key[1]);
        }
        return mapper.list(scope.tenantId(), scope.access().membershipId(), unread, type == null ? null : type.name(),
                afterAt, afterId, page.size()).stream().map(NotificationInbox::view).toList();
    }

    public long unreadCount() {
        var scope = current();
        return mapper.unreadCount(scope.tenantId(), scope.access().membershipId());
    }

    public NotificationMapper.Stamp stamp(Scope scope) {
        scope.access().require(PERMISSION);
        return mapper.stamp(scope.tenantId(), scope.access().membershipId());
    }

    @Transactional
    public Item read(UUID id) {
        var scope = lock();
        UUID member = scope.access().membershipId();
        mapper.read(scope.tenantId(), member, id, Input.utcNow(clock));
        var item = mapper.find(scope.tenantId(), member, id);
        if (item == null) throw ApiFailure.missing();
        return view(item);
    }

    @Transactional
    public int readAll() {
        var scope = lock();
        return mapper.read(scope.tenantId(), scope.access().membershipId(), null, Input.utcNow(clock));
    }

    private Scope current() {
        var scope = context.current();
        scope.access().require(PERMISSION);
        return scope;
    }

    private Scope lock() {
        var initial = current();
        identities.lock(initial.principal());
        if (tenants.lockTenant(initial.tenantId()) == null) throw ApiFailure.missing();
        var scope = context.resolve(initial.tenantId(), initial.principal());
        scope.access().require(PERMISSION);
        return scope;
    }

    private static Item view(NotificationMapper.Row row) {
        var type = NotificationType.valueOf(row.type());
        return new Item(row.id(), row.ticketId(), type, type.title(), type.summary(), row.createdAt().toInstant(ZoneOffset.UTC),
                row.readAt() == null ? null : row.readAt().toInstant(ZoneOffset.UTC));
    }
}
