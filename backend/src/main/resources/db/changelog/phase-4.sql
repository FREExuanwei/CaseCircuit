--liquibase formatted sql

--changeset casecircuit:phase4-business-calendars
CREATE TABLE business_calendars (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    calendar_key VARCHAR(50) NOT NULL,
    revision INT NOT NULL,
    zone_id VARCHAR(80) NOT NULL,
    tzdb_version VARCHAR(25) NOT NULL,
    zone_rules TEXT NOT NULL,
    rules_from DATE NOT NULL,
    rules_until DATE NOT NULL,
    weekly_intervals TEXT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT uq_business_calendars_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_business_calendars_revision UNIQUE (tenant_id,calendar_key,revision),
    CONSTRAINT fk_business_calendars_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT ck_business_calendars_revision CHECK (revision > 0),
    CONSTRAINT ck_business_calendars_bounds CHECK (rules_from < rules_until),
    CONSTRAINT ck_business_calendars_values CHECK (CHAR_LENGTH(TRIM(calendar_key)) > 0
        AND CHAR_LENGTH(TRIM(zone_id)) > 0 AND CHAR_LENGTH(TRIM(tzdb_version)) > 0
        AND CHAR_LENGTH(zone_rules) > 0 AND CHAR_LENGTH(weekly_intervals) > 0)
) ENGINE=InnoDB;
--rollback DROP TABLE business_calendars;

--changeset casecircuit:phase4-business-calendar-exceptions
CREATE TABLE business_calendar_exceptions (
    tenant_id BINARY(16) NOT NULL,
    calendar_id BINARY(16) NOT NULL,
    local_business_date DATE NOT NULL,
    intervals TEXT NOT NULL,
    label VARCHAR(100),
    PRIMARY KEY (tenant_id,calendar_id,local_business_date),
    CONSTRAINT fk_calendar_exceptions_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_calendar_exceptions_calendar FOREIGN KEY (tenant_id,calendar_id) REFERENCES business_calendars(tenant_id,id),
    CONSTRAINT ck_calendar_exceptions_intervals CHECK (CHAR_LENGTH(intervals) > 0)
) ENGINE=InnoDB;
--rollback DROP TABLE business_calendar_exceptions;

--changeset casecircuit:phase4-sla-policies
CREATE TABLE sla_policies (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    name VARCHAR(100) NOT NULL,
    priority VARCHAR(2) NOT NULL,
    revision INT NOT NULL,
    calendar_id BINARY(16) NOT NULL,
    response_minutes INT NOT NULL,
    resolution_minutes INT NOT NULL,
    warning_pct TINYINT NOT NULL,
    effective_at DATETIME(6) NOT NULL,
    retired_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    active_slot TINYINT GENERATED ALWAYS AS (CASE WHEN retired_at IS NULL THEN 1 ELSE NULL END),
    CONSTRAINT uq_sla_policies_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_sla_policies_revision UNIQUE (tenant_id,priority,revision),
    CONSTRAINT uq_sla_policies_active UNIQUE (tenant_id,priority,active_slot),
    CONSTRAINT fk_sla_policies_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_sla_policies_calendar FOREIGN KEY (tenant_id,calendar_id) REFERENCES business_calendars(tenant_id,id),
    CONSTRAINT ck_sla_policies_priority CHECK (CASE priority WHEN 'P1' THEN 1 WHEN 'P2' THEN 1 WHEN 'P3' THEN 1
        WHEN 'P4' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_sla_policies_limits CHECK (revision > 0 AND response_minutes > 0 AND resolution_minutes > 0
        AND warning_pct BETWEEN 1 AND 99 AND CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT ck_sla_policies_dates CHECK (retired_at IS NULL OR retired_at >= effective_at),
    INDEX sla_policies_effective (tenant_id,priority,effective_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE sla_policies;

--changeset casecircuit:phase4-ticket-sla-cycles
CREATE TABLE ticket_sla_cycles (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    ticket_id BINARY(16) NOT NULL,
    policy_id BINARY(16) NOT NULL,
    cycle_no INT NOT NULL,
    opened_at DATETIME(6) NOT NULL,
    ended_at DATETIME(6),
    end_kind VARCHAR(16),
    response_due_at DATETIME(6),
    responded_at DATETIME(6),
    response_work_seconds BIGINT,
    response_warning_at DATETIME(6),
    response_breached_at DATETIME(6),
    resolution_due_at DATETIME(6),
    resolution_work_seconds BIGINT NOT NULL DEFAULT 0,
    resolution_warning_at DATETIME(6),
    resolution_breached_at DATETIME(6),
    last_resumed_at DATETIME(6) NOT NULL,
    paused_at DATETIME(6),
    next_check_at DATETIME(6),
    failure_count INT NOT NULL DEFAULT 0,
    resolved_by BINARY(16),
    version BIGINT NOT NULL DEFAULT 1,
    open_slot TINYINT GENERATED ALWAYS AS (CASE WHEN ended_at IS NULL THEN 1 ELSE NULL END),
    CONSTRAINT uq_sla_cycles_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_sla_cycles_number UNIQUE (tenant_id,ticket_id,cycle_no),
    CONSTRAINT uq_sla_cycles_open UNIQUE (tenant_id,ticket_id,open_slot),
    CONSTRAINT fk_sla_cycles_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_sla_cycles_ticket FOREIGN KEY (tenant_id,ticket_id) REFERENCES tickets(tenant_id,id),
    CONSTRAINT fk_sla_cycles_policy FOREIGN KEY (tenant_id,policy_id) REFERENCES sla_policies(tenant_id,id),
    CONSTRAINT fk_sla_cycles_resolver FOREIGN KEY (tenant_id,resolved_by) REFERENCES tenant_memberships(tenant_id,id),
    CONSTRAINT ck_sla_cycles_counters CHECK (cycle_no > 0 AND version > 0 AND failure_count >= 0
        AND resolution_work_seconds >= 0 AND (response_work_seconds IS NULL OR response_work_seconds >= 0)),
    CONSTRAINT ck_sla_cycles_end CHECK ((ended_at IS NULL AND end_kind IS NULL) OR
        (ended_at IS NOT NULL AND ended_at >= opened_at AND next_check_at IS NULL
            AND CASE end_kind WHEN 'RESOLVED' THEN 1 WHEN 'CANCELLED' THEN 1 ELSE 0 END = 1)),
    CONSTRAINT ck_sla_cycles_response CHECK (cycle_no = 1 OR (response_due_at IS NULL AND responded_at IS NULL
        AND response_work_seconds IS NULL AND response_warning_at IS NULL AND response_breached_at IS NULL)),
    INDEX sla_cycles_next_check (next_check_at,tenant_id,id),
    INDEX sla_cycles_opened (tenant_id,opened_at,id),
    INDEX sla_cycles_ended (tenant_id,ended_at,resolved_by,id)
) ENGINE=InnoDB;
--rollback DROP TABLE ticket_sla_cycles;

--changeset casecircuit:phase4-sla-milestones
CREATE TABLE sla_milestones (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    cycle_id BINARY(16) NOT NULL,
    metric VARCHAR(12) NOT NULL,
    kind VARCHAR(12) NOT NULL,
    effective_at DATETIME(6) NOT NULL,
    recorded_at DATETIME(6) NOT NULL,
    CONSTRAINT uq_sla_milestones_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_sla_milestones_once UNIQUE (tenant_id,cycle_id,metric,kind),
    CONSTRAINT fk_sla_milestones_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_sla_milestones_cycle FOREIGN KEY (tenant_id,cycle_id) REFERENCES ticket_sla_cycles(tenant_id,id),
    CONSTRAINT ck_sla_milestones_metric CHECK (CASE metric WHEN 'RESPONSE' THEN 1 WHEN 'RESOLUTION' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_sla_milestones_kind CHECK (CASE kind WHEN 'WARNING' THEN 1 WHEN 'BREACH' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_sla_milestones_dates CHECK (effective_at <= recorded_at),
    INDEX sla_milestones_effective (tenant_id,effective_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE sla_milestones;

--changeset casecircuit:phase4-notification-outbox
CREATE TABLE notification_outbox (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    ticket_id BINARY(16) NOT NULL,
    event_key VARCHAR(160) NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    visibility VARCHAR(10) NOT NULL,
    schema_version INT NOT NULL DEFAULT 1,
    payload TEXT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempt_count INT NOT NULL DEFAULT 0,
    available_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    processed_at DATETIME(6),
    last_error_code VARCHAR(60),
    CONSTRAINT uq_notification_outbox_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_notification_outbox_event UNIQUE (tenant_id,event_key),
    CONSTRAINT fk_notification_outbox_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_notification_outbox_ticket FOREIGN KEY (tenant_id,ticket_id) REFERENCES tickets(tenant_id,id),
    CONSTRAINT ck_notification_outbox_visibility CHECK (CASE visibility WHEN 'PUBLIC' THEN 1 WHEN 'INTERNAL' THEN 1
        ELSE 0 END = 1),
    CONSTRAINT ck_notification_outbox_status CHECK (CASE status WHEN 'PENDING' THEN 1 WHEN 'PROCESSED' THEN 1
        WHEN 'FAILED' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_notification_outbox_counters CHECK (schema_version > 0 AND attempt_count >= 0),
    INDEX notification_outbox_available (status,available_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE notification_outbox;
