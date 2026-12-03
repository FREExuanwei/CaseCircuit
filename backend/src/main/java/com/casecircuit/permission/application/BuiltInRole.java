package com.casecircuit.permission.application;

import java.util.Set;
import java.util.stream.Collectors;

import com.casecircuit.common.web.ApiFailure;

public enum BuiltInRole {
    TENANT_OWNER("Tenant Owner", Set.of(
        "tenant.read", "tenant.manage", "tenant.owner.transfer", "members.read",
        "members.manage", "roles.read", "roles.assign", "category.read",
        "category.manage", "ticket.assignee.read", "ticket.create", "ticket.draft.edit",
        "ticket.read.self", "ticket.read.tenant", "ticket.triage", "ticket.assign",
        "ticket.cancel.self", "ticket.cancel.manage", "ticket.finish.self", "ticket.finish.manage",
        "ticket.comment.public", "ticket.comment.internal", "ticket.attachment.read", "ticket.attachment.write",
        "notification.self", "sla.read", "sla.manage", "analytics.read",
        "audit.read")),

    TENANT_ADMIN("Tenant Admin", Set.of(
        "tenant.read", "tenant.manage", "members.read", "members.manage",
        "roles.read", "roles.assign", "category.read", "category.manage",
        "ticket.assignee.read", "ticket.create", "ticket.draft.edit", "ticket.read.self",
        "ticket.read.tenant", "ticket.triage", "ticket.assign", "ticket.cancel.self",
        "ticket.cancel.manage", "ticket.finish.self", "ticket.finish.manage", "ticket.comment.public",
        "ticket.comment.internal", "ticket.attachment.read", "ticket.attachment.write", "notification.self",
        "sla.read", "sla.manage", "analytics.read",
        "audit.read")),

    DISPATCHER("Dispatcher", Set.of(
        "tenant.read", "category.read", "ticket.assignee.read", "ticket.create",
        "ticket.draft.edit", "ticket.read.self", "ticket.read.tenant", "ticket.triage",
        "ticket.assign", "ticket.cancel.self", "ticket.cancel.manage", "ticket.finish.self",
        "ticket.comment.public", "ticket.comment.internal", "ticket.attachment.read", "ticket.attachment.write",
        "notification.self", "sla.read",
        "analytics.read")),

    AGENT("Agent", Set.of(
        "tenant.read", "category.read", "ticket.create", "ticket.draft.edit",
        "ticket.read.self", "ticket.read.assigned", "ticket.work", "ticket.cancel.self",
        "ticket.finish.self", "ticket.comment.public", "ticket.comment.internal", "ticket.attachment.read",
        "ticket.attachment.write", "notification.self",
        "sla.read")),

    REQUESTER("Requester", Set.of(
        "tenant.read", "category.read", "ticket.create", "ticket.draft.edit",
        "ticket.read.self", "ticket.cancel.self", "ticket.finish.self", "ticket.comment.public",
        "ticket.attachment.read", "ticket.attachment.write", "notification.self",
        "sla.read"));

    private final String displayName;
    private final Set<String> permissions;

    BuiltInRole(String displayName, Set<String> permissions) {
        this.displayName = displayName;
        this.permissions = permissions;
    }

    public String displayName() { return displayName; }
    public Set<String> permissions() { return permissions; }

    public static Set<BuiltInRole> requested(Set<String> codes) {
        try {
            return codes.stream().map(BuiltInRole::valueOf).collect(Collectors.toUnmodifiableSet());
        } catch (IllegalArgumentException e) {
            throw ApiFailure.invalid("Select recognized roles.");
        }
    }
}
