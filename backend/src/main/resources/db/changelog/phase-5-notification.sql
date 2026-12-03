--liquibase formatted sql

--changeset casecircuit:phase5-notifications
CREATE TABLE notifications (
    id BINARY(16) PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    outbox_id BINARY(16) NOT NULL,
    recipient_member_id BINARY(16) NOT NULL,
    type VARCHAR(40) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    read_at DATETIME(6),
    CONSTRAINT uq_notifications_recipient UNIQUE (tenant_id,outbox_id,recipient_member_id),
    CONSTRAINT fk_notifications_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT fk_notifications_outbox FOREIGN KEY (tenant_id,outbox_id) REFERENCES notification_outbox(tenant_id,id),
    CONSTRAINT fk_notifications_recipient FOREIGN KEY (tenant_id,recipient_member_id) REFERENCES tenant_memberships(tenant_id,id),
    INDEX notifications_recipient_created (tenant_id,recipient_member_id,created_at,id),
    INDEX notifications_recipient_read (tenant_id,recipient_member_id,read_at,created_at,id)
) ENGINE=InnoDB;
--rollback DROP TABLE notifications;
