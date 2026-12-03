--liquibase formatted sql

--changeset casecircuit:phase5-ticket-attachments
CREATE TABLE ticket_attachments (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    ticket_id BINARY(16) NOT NULL,
    uploaded_by BINARY(16) NOT NULL,
    storage_key VARCHAR(36) NOT NULL,
    display_name VARCHAR(180) NOT NULL,
    content_type VARCHAR(80) NOT NULL,
    byte_size BIGINT NOT NULL,
    content_sha256 BINARY(32),
    visibility VARCHAR(10) NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    scan_due_at DATETIME(6),
    scanned_at DATETIME(6),
    cleanup_due_at DATETIME(6),
    scan_attempts INT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_ticket_attachments_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_ticket_attachments_storage_key UNIQUE (storage_key),
    CONSTRAINT fk_ticket_attachments_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_ticket_attachments_ticket FOREIGN KEY (tenant_id,ticket_id) REFERENCES tickets(tenant_id,id),
    CONSTRAINT fk_ticket_attachments_uploader FOREIGN KEY (tenant_id,uploaded_by) REFERENCES tenant_memberships(tenant_id,id),
    CONSTRAINT ck_ticket_attachments_size CHECK (byte_size BETWEEN 1 AND 10485760),
    CONSTRAINT ck_ticket_attachments_content_type CHECK (CASE content_type WHEN 'image/jpeg' THEN 1
        WHEN 'image/png' THEN 1 WHEN 'text/plain' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_ticket_attachments_versions CHECK (scan_attempts >= 0 AND version >= 1),
    CONSTRAINT ck_ticket_attachments_visibility CHECK (CASE visibility WHEN 'PUBLIC' THEN 1 WHEN 'INTERNAL' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_ticket_attachments_status CHECK (CASE status WHEN 'RESERVED' THEN 1 WHEN 'QUARANTINED' THEN 1
        WHEN 'AVAILABLE' THEN 1 WHEN 'REJECTED' THEN 1 WHEN 'EXPIRED' THEN 1 WHEN 'SCAN_UNAVAILABLE' THEN 1
        WHEN 'REMOVED' THEN 1 ELSE 0 END = 1),
    CONSTRAINT ck_ticket_attachments_available CHECK (status <> 'AVAILABLE' OR
        (content_sha256 IS NOT NULL AND scanned_at IS NOT NULL AND scan_due_at IS NULL AND cleanup_due_at IS NULL)),
    INDEX ticket_attachments_created (tenant_id,ticket_id,created_at,id),
    INDEX ticket_attachments_quota (tenant_id,ticket_id,status),
    INDEX ticket_attachments_scan (scan_due_at,tenant_id,id),
    INDEX ticket_attachments_cleanup (cleanup_due_at,tenant_id,id)
) ENGINE=InnoDB;
--rollback DROP TABLE ticket_attachments;
