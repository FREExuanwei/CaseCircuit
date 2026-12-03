--liquibase formatted sql

--changeset casecircuit:phase3-ticket-categories
CREATE TABLE ticket_categories (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    code VARCHAR(50) NOT NULL,
    name VARCHAR(100) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT uq_ticket_categories_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_ticket_categories_code UNIQUE (tenant_id,code),
    CONSTRAINT fk_ticket_categories_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT ck_ticket_categories_fields CHECK (CHAR_LENGTH(TRIM(code)) > 0 AND CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT ck_ticket_categories_active CHECK (active BETWEEN FALSE AND TRUE),
    INDEX ticket_categories_active (tenant_id,active,id)
) ENGINE=InnoDB;
--rollback DROP TABLE ticket_categories;

--changeset casecircuit:phase3-tickets
CREATE TABLE tickets (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    number BIGINT,
    requester_member_id BINARY(16) NOT NULL,
    current_assignee_id BINARY(16),
    category_id BINARY(16),
    title VARCHAR(120) NOT NULL,
    description TEXT NOT NULL,
    priority VARCHAR(2) NOT NULL DEFAULT 'P3',
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    version BIGINT NOT NULL DEFAULT 1,
    cycle_no INT NOT NULL DEFAULT 0,
    waiting_reason VARCHAR(25),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    first_submitted_at DATETIME(6),
    last_resolved_at DATETIME(6),
    archived_at DATETIME(6),
    CONSTRAINT uq_tickets_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_tickets_number UNIQUE (tenant_id,number),
    CONSTRAINT fk_tickets_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_tickets_requester FOREIGN KEY (tenant_id,requester_member_id) REFERENCES tenant_memberships(tenant_id,id),
    CONSTRAINT fk_tickets_assignee FOREIGN KEY (tenant_id,current_assignee_id) REFERENCES tenant_memberships(tenant_id,id),
    CONSTRAINT fk_tickets_category FOREIGN KEY (tenant_id,category_id) REFERENCES ticket_categories(tenant_id,id),
    CONSTRAINT ck_tickets_priority CHECK (CASE priority WHEN 'P1' THEN 1 WHEN 'P2' THEN 1 WHEN 'P3' THEN 1
            WHEN 'P4' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_tickets_status CHECK (CASE status WHEN 'DRAFT' THEN 1 WHEN 'SUBMITTED' THEN 1 WHEN 'ASSIGNED' THEN 1
            WHEN 'IN_PROGRESS' THEN 1 WHEN 'PENDING' THEN 1 WHEN 'RESOLVED' THEN 1 WHEN 'CLOSED' THEN 1
            WHEN 'REOPENED' THEN 1 WHEN 'CANCELLED' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_tickets_version CHECK (version >= 1 AND cycle_no >= 0),
    CONSTRAINT ck_tickets_distinct_assignee CHECK (current_assignee_id IS NULL OR current_assignee_id <> requester_member_id),
    CONSTRAINT ck_tickets_waiting CHECK ((status = 'PENDING' AND
            CASE waiting_reason WHEN 'WAITING_REQUESTER' THEN 1 WHEN 'WAITING_EXTERNAL' THEN 1 ELSE 0 END = 1)
        OR (status <> 'PENDING' AND waiting_reason IS NULL)),
    CONSTRAINT ck_tickets_submission CHECK (
        (number IS NULL AND first_submitted_at IS NULL AND cycle_no = 0
            AND CASE status WHEN 'DRAFT' THEN 1 WHEN 'CANCELLED' THEN 1 ELSE 0 END = 1)
        OR (number IS NOT NULL AND number > 0 AND first_submitted_at IS NOT NULL AND cycle_no > 0
            AND status <> 'DRAFT' AND category_id IS NOT NULL
            AND CHAR_LENGTH(TRIM(title)) > 0 AND CHAR_LENGTH(TRIM(description)) > 0)),
    INDEX tickets_updated (tenant_id,updated_at,id),
    INDEX tickets_created (tenant_id,created_at,id),
    INDEX tickets_status_updated (tenant_id,status,updated_at,id),
    INDEX tickets_priority_updated (tenant_id,priority,updated_at,id),
    INDEX tickets_requester_updated (tenant_id,requester_member_id,updated_at,id),
    INDEX tickets_assignee_updated (tenant_id,current_assignee_id,updated_at,id),
    INDEX tickets_assignee_status (tenant_id,current_assignee_id,status,updated_at,id),
    INDEX tickets_category_updated (tenant_id,category_id,updated_at,id),
    INDEX tickets_submitted (tenant_id,first_submitted_at,id),
    INDEX tickets_category_submitted (tenant_id,category_id,first_submitted_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE tickets;

--changeset casecircuit:phase3-ticket-assignments
CREATE TABLE ticket_assignments (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    ticket_id BINARY(16) NOT NULL,
    assignee_member_id BINARY(16) NOT NULL,
    actor_member_id BINARY(16) NOT NULL,
    started_at DATETIME(6) NOT NULL,
    ended_at DATETIME(6),
    reason VARCHAR(500),
    active_slot TINYINT GENERATED ALWAYS AS (CASE WHEN ended_at IS NULL THEN 1 ELSE NULL END),
    CONSTRAINT uq_ticket_assignments_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_ticket_assignments_open UNIQUE (tenant_id,ticket_id,active_slot),
    CONSTRAINT fk_ticket_assignments_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_ticket_assignments_ticket FOREIGN KEY (tenant_id,ticket_id) REFERENCES tickets(tenant_id,id),
    CONSTRAINT fk_ticket_assignments_assignee FOREIGN KEY (tenant_id,assignee_member_id) REFERENCES tenant_memberships(tenant_id,id),
    CONSTRAINT fk_ticket_assignments_actor FOREIGN KEY (tenant_id,actor_member_id) REFERENCES tenant_memberships(tenant_id,id),
    CONSTRAINT ck_ticket_assignments_dates CHECK (ended_at IS NULL OR ended_at >= started_at),
    INDEX ticket_assignments_started (tenant_id,ticket_id,started_at,id),
    INDEX ticket_assignments_assignee (tenant_id,assignee_member_id,ended_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE ticket_assignments;

--changeset casecircuit:phase3-ticket-status-histories
CREATE TABLE ticket_status_histories (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    ticket_id BINARY(16) NOT NULL,
    actor_member_id BINARY(16) NOT NULL,
    command VARCHAR(20) NOT NULL,
    from_state VARCHAR(20) NOT NULL,
    to_state VARCHAR(20) NOT NULL,
    ticket_version BIGINT NOT NULL,
    cycle_no INT NOT NULL,
    reason VARCHAR(500),
    reason_visibility VARCHAR(10) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    CONSTRAINT uq_ticket_status_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_ticket_status_version UNIQUE (tenant_id,ticket_id,ticket_version),
    CONSTRAINT fk_ticket_status_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_ticket_status_ticket FOREIGN KEY (tenant_id,ticket_id) REFERENCES tickets(tenant_id,id),
    CONSTRAINT fk_ticket_status_actor FOREIGN KEY (tenant_id,actor_member_id) REFERENCES tenant_memberships(tenant_id,id),
    CONSTRAINT ck_ticket_status_command CHECK (CASE command WHEN 'SUBMIT' THEN 1 WHEN 'ASSIGN' THEN 1
            WHEN 'TRANSFER' THEN 1 WHEN 'START' THEN 1 WHEN 'WAIT' THEN 1 WHEN 'RESUME' THEN 1 WHEN 'RESOLVE' THEN 1
            WHEN 'CLOSE' THEN 1 WHEN 'REOPEN' THEN 1 WHEN 'CANCEL' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_ticket_status_from CHECK (CASE from_state WHEN 'DRAFT' THEN 1 WHEN 'SUBMITTED' THEN 1
            WHEN 'ASSIGNED' THEN 1 WHEN 'IN_PROGRESS' THEN 1 WHEN 'PENDING' THEN 1 WHEN 'RESOLVED' THEN 1
            WHEN 'CLOSED' THEN 1 WHEN 'REOPENED' THEN 1 WHEN 'CANCELLED' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_ticket_status_to CHECK (CASE to_state WHEN 'DRAFT' THEN 1 WHEN 'SUBMITTED' THEN 1
            WHEN 'ASSIGNED' THEN 1 WHEN 'IN_PROGRESS' THEN 1 WHEN 'PENDING' THEN 1 WHEN 'RESOLVED' THEN 1
            WHEN 'CLOSED' THEN 1 WHEN 'REOPENED' THEN 1 WHEN 'CANCELLED' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_ticket_status_version CHECK (ticket_version >= 1 AND cycle_no >= 0),
    CONSTRAINT ck_ticket_status_visibility CHECK (CASE reason_visibility WHEN 'PUBLIC' THEN 1 WHEN 'INTERNAL' THEN 1
            ELSE 0 END = 1),
    INDEX ticket_status_occurred (tenant_id,ticket_id,occurred_at,id),
    INDEX ticket_status_destination (tenant_id,to_state,occurred_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE ticket_status_histories;

--changeset casecircuit:phase3-ticket-triage-histories
CREATE TABLE ticket_triage_histories (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    ticket_id BINARY(16) NOT NULL,
    actor_member_id BINARY(16) NOT NULL,
    old_category_id BINARY(16),
    new_category_id BINARY(16),
    old_priority VARCHAR(2) NOT NULL,
    new_priority VARCHAR(2) NOT NULL,
    ticket_version BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    CONSTRAINT uq_ticket_triage_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_ticket_triage_version UNIQUE (tenant_id,ticket_id,ticket_version),
    CONSTRAINT fk_ticket_triage_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_ticket_triage_ticket FOREIGN KEY (tenant_id,ticket_id) REFERENCES tickets(tenant_id,id),
    CONSTRAINT fk_ticket_triage_actor FOREIGN KEY (tenant_id,actor_member_id) REFERENCES tenant_memberships(tenant_id,id),
    CONSTRAINT fk_ticket_triage_old_category FOREIGN KEY (tenant_id,old_category_id) REFERENCES ticket_categories(tenant_id,id),
    CONSTRAINT fk_ticket_triage_new_category FOREIGN KEY (tenant_id,new_category_id) REFERENCES ticket_categories(tenant_id,id),
    CONSTRAINT ck_ticket_triage_priority CHECK (
            CASE old_priority WHEN 'P1' THEN 1 WHEN 'P2' THEN 1 WHEN 'P3' THEN 1 WHEN 'P4' THEN 1 ELSE 0 END = 1
        AND CASE new_priority WHEN 'P1' THEN 1 WHEN 'P2' THEN 1 WHEN 'P3' THEN 1 WHEN 'P4' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_ticket_triage_version CHECK (ticket_version >= 1),
    CONSTRAINT ck_ticket_triage_reason CHECK (CHAR_LENGTH(TRIM(reason)) > 0),
    INDEX ticket_triage_occurred (tenant_id,ticket_id,occurred_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE ticket_triage_histories;

--changeset casecircuit:phase3-ticket-comments
CREATE TABLE ticket_comments (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    ticket_id BINARY(16) NOT NULL,
    author_member_id BINARY(16) NOT NULL,
    body TEXT NOT NULL,
    visibility VARCHAR(10) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT uq_ticket_comments_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT fk_ticket_comments_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_ticket_comments_ticket FOREIGN KEY (tenant_id,ticket_id) REFERENCES tickets(tenant_id,id),
    CONSTRAINT fk_ticket_comments_author FOREIGN KEY (tenant_id,author_member_id) REFERENCES tenant_memberships(tenant_id,id),
    CONSTRAINT ck_ticket_comments_body CHECK (CHAR_LENGTH(TRIM(body)) > 0),
    CONSTRAINT ck_ticket_comments_visibility CHECK (CASE visibility WHEN 'PUBLIC' THEN 1 WHEN 'INTERNAL' THEN 1
            ELSE 0 END = 1),
    INDEX ticket_comments_created (tenant_id,ticket_id,created_at,id),
    INDEX ticket_comments_visibility (tenant_id,ticket_id,visibility,created_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE ticket_comments;
