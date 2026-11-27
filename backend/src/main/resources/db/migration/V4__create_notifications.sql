CREATE TABLE notifications (
    id UUID NOT NULL,
    recipient_id UUID NOT NULL,
    organization_id UUID NOT NULL,
    task_id UUID NOT NULL,
    notification_type VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    read_at TIMESTAMPTZ,
    CONSTRAINT pk_notifications PRIMARY KEY (id),
    CONSTRAINT fk_notifications_recipient
        FOREIGN KEY (recipient_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT fk_notifications_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id) ON DELETE RESTRICT,
    CONSTRAINT fk_notifications_task
        FOREIGN KEY (task_id) REFERENCES tasks (id) ON DELETE RESTRICT,
    CONSTRAINT ck_notifications_notification_type
        CHECK (notification_type IN ('TASK_ASSIGNED', 'TASK_REASSIGNED'))
);

CREATE INDEX ix_notifications_recipient_organization_timeline
    ON notifications (recipient_id, organization_id, created_at DESC, id DESC);

CREATE INDEX ix_notifications_unread_recipient_organization
    ON notifications (recipient_id, organization_id)
    WHERE read_at IS NULL;
