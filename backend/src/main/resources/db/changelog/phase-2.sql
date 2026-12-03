--liquibase formatted sql

--changeset casecircuit:phase2-users
CREATE TABLE users (
    id BINARY(16) PRIMARY KEY,
    email_key VARCHAR(254) NOT NULL UNIQUE,
    display_name VARCHAR(100) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (CASE status WHEN 'ACTIVE' THEN 1 WHEN 'DISABLED' THEN 1 ELSE 0 END = 1),
    platform_admin BOOLEAN NOT NULL DEFAULT FALSE,
    session_version BIGINT NOT NULL DEFAULT 0 CHECK (session_version >= 0),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    INDEX users_status (status,id)
) ENGINE=InnoDB;
--rollback DROP TABLE users;

--changeset casecircuit:phase2-tenants
CREATE TABLE tenants (
    id BINARY(16) PRIMARY KEY,
    slug VARCHAR(63) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    report_zone VARCHAR(80) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (CASE status WHEN 'ACTIVE' THEN 1 WHEN 'DISABLED' THEN 1 ELSE 0 END = 1),
    owner_member_id BINARY(16),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    INDEX tenants_status (status,id)
) ENGINE=InnoDB;
--rollback DROP TABLE tenants;

--changeset casecircuit:phase2-memberships
CREATE TABLE tenant_memberships (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    user_id BINARY(16) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (CASE status WHEN 'ACTIVE' THEN 1 WHEN 'DISABLED' THEN 1 ELSE 0 END = 1),
    joined_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE (tenant_id,id),
    UNIQUE (tenant_id,user_id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    FOREIGN KEY (user_id) REFERENCES users(id),
    INDEX memberships_user (user_id,status,tenant_id),
    INDEX memberships_status (tenant_id,status,id)
) ENGINE=InnoDB;
--rollback DROP TABLE tenant_memberships;

--changeset casecircuit:phase2-owner-reference
ALTER TABLE tenants ADD CONSTRAINT fk_tenants_owner
    FOREIGN KEY (id,owner_member_id) REFERENCES tenant_memberships(tenant_id,id);
--rollback ALTER TABLE tenants DROP CONSTRAINT fk_tenants_owner;

--changeset casecircuit:phase2-invitations
CREATE TABLE tenant_invitations (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    email_key VARCHAR(254) NOT NULL,
    token_digest BINARY(32) NOT NULL UNIQUE,
    invited_by BINARY(16) NOT NULL,
    accepted_by BINARY(16),
    expires_at DATETIME(6) NOT NULL,
    accepted_at DATETIME(6),
    revoked_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    UNIQUE (tenant_id,id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    FOREIGN KEY (tenant_id,invited_by) REFERENCES tenant_memberships(tenant_id,id),
    FOREIGN KEY (tenant_id,accepted_by) REFERENCES tenant_memberships(tenant_id,id),
    CHECK ((accepted_by IS NULL AND accepted_at IS NULL) OR
           (accepted_by IS NOT NULL AND accepted_at IS NOT NULL AND revoked_at IS NULL)),
    INDEX invitations_email (tenant_id,email_key,expires_at),
    INDEX invitations_expiry (expires_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE tenant_invitations;

--changeset casecircuit:phase2-roles
CREATE TABLE roles (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    role_code VARCHAR(40) NOT NULL,
    name VARCHAR(80) NOT NULL,
    is_builtin BOOLEAN NOT NULL,
    created_at DATETIME(6) NOT NULL,
    UNIQUE (tenant_id,id),
    UNIQUE (tenant_id,role_code),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id)
) ENGINE=InnoDB;
--rollback DROP TABLE roles;

--changeset casecircuit:phase2-permissions
CREATE TABLE permissions (
    code VARCHAR(80) PRIMARY KEY,
    description VARCHAR(255) NOT NULL
) ENGINE=InnoDB;
--rollback DROP TABLE permissions;

--changeset casecircuit:phase2-role-permissions
CREATE TABLE role_permissions (
    tenant_id BINARY(16) NOT NULL,
    role_id BINARY(16) NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    PRIMARY KEY (tenant_id,role_id,permission_code),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    FOREIGN KEY (tenant_id,role_id) REFERENCES roles(tenant_id,id),
    FOREIGN KEY (permission_code) REFERENCES permissions(code),
    INDEX role_permissions_code (permission_code,tenant_id,role_id)
) ENGINE=InnoDB;
--rollback DROP TABLE role_permissions;

--changeset casecircuit:phase2-membership-roles
CREATE TABLE membership_roles (
    tenant_id BINARY(16) NOT NULL,
    membership_id BINARY(16) NOT NULL,
    role_id BINARY(16) NOT NULL,
    granted_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id,membership_id,role_id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    FOREIGN KEY (tenant_id,membership_id) REFERENCES tenant_memberships(tenant_id,id),
    FOREIGN KEY (tenant_id,role_id) REFERENCES roles(tenant_id,id),
    INDEX membership_roles_role (tenant_id,role_id,membership_id)
) ENGINE=InnoDB;
--rollback DROP TABLE membership_roles;

--changeset casecircuit:phase2-ticket-counters
CREATE TABLE tenant_ticket_counters (
    tenant_id BINARY(16) PRIMARY KEY,
    last_number BIGINT NOT NULL DEFAULT 0 CHECK (last_number >= 0),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id)
) ENGINE=InnoDB;
--rollback DROP TABLE tenant_ticket_counters;

--changeset casecircuit:phase2-idempotency
CREATE TABLE idempotency_records (
    id BINARY(16) PRIMARY KEY,
    actor_user_id BINARY(16) NOT NULL,
    tenant_id BINARY(16),
    scope_key VARCHAR(48) NOT NULL,
    operation VARCHAR(150) NOT NULL,
    key_digest BINARY(32) NOT NULL,
    request_hash BINARY(32) NOT NULL,
    result TEXT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    FOREIGN KEY (actor_user_id) REFERENCES users(id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    UNIQUE (actor_user_id,scope_key,operation,key_digest),
    INDEX idempotency_expiry (expires_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE idempotency_records;

--changeset casecircuit:phase2-audit
CREATE TABLE audit_logs (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16),
    actor_user_id BINARY(16),
    actor_member_ref BINARY(16),
    action VARCHAR(80) NOT NULL,
    target_type VARCHAR(35) NOT NULL,
    target_id BINARY(16),
    outcome VARCHAR(16) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    detail VARCHAR(500),
    occurred_at DATETIME(6) NOT NULL,
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    FOREIGN KEY (actor_user_id) REFERENCES users(id),
    INDEX audit_tenant_time (tenant_id,occurred_at,id),
    INDEX audit_tenant_target (tenant_id,target_id,occurred_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE audit_logs;

--changeset casecircuit:phase2-governance-lock
CREATE TABLE platform_governance (
    id INT PRIMARY KEY CHECK (id = 1)
) ENGINE=InnoDB;
--rollback DROP TABLE platform_governance;

--changeset casecircuit:phase2-governance-seed
INSERT INTO platform_governance (id) VALUES (1);
--rollback DELETE FROM platform_governance WHERE id = 1;

--changeset casecircuit:phase2-permission-codes
INSERT INTO permissions (code, description) VALUES
    ('platform.users.read', '账号最小信息'),
    ('platform.users.manage', '账号启停'),
    ('platform.tenants.read', '租户元数据'),
    ('platform.tenants.manage', '租户启停'),
    ('platform.audit.read', '平台审计'),
    ('tenant.read', '组织信息和自己的权限'),
    ('tenant.manage', '名称与报告时区'),
    ('tenant.owner.transfer', '转让所有权'),
    ('members.read', '成员管理目录'),
    ('members.manage', '邀请与成员启停'),
    ('roles.read', '权限目录及角色详情'),
    ('roles.assign', '变更成员角色'),
    ('category.read', '查看启用类别'),
    ('category.manage', '创建、改名、停用或恢复类别'),
    ('ticket.assignee.read', '可分派人员列表'),
    ('ticket.create', '创建草稿'),
    ('ticket.draft.edit', '编辑和提交草稿'),
    ('ticket.read.self', '本人详情和时间线'),
    ('ticket.read.assigned', '已分派详情'),
    ('ticket.read.tenant', '队列与租户详情'),
    ('ticket.triage', '归类、调优先级'),
    ('ticket.assign', '分派与转交'),
    ('ticket.work', '开始、等待、恢复、解决'),
    ('ticket.cancel.self', '自助取消'),
    ('ticket.cancel.manage', '调度取消'),
    ('ticket.finish.self', '关闭和重开'),
    ('ticket.finish.manage', '管理关闭和重开'),
    ('ticket.comment.public', '公开评论'),
    ('ticket.comment.internal', '内部备注和阅读'),
    ('ticket.attachment.read', '下载和读元数据'),
    ('ticket.attachment.write', '上传'),
    ('notification.self', '自己的消息、读状态'),
    ('sla.read', '工单时效视图'),
    ('sla.manage', '日历与 SLA 策略版本'),
    ('analytics.read', '组织运营统计'),
    ('audit.read', '脱敏组织审计');
--rollback DELETE FROM permissions;
