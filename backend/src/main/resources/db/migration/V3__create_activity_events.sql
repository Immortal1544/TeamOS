CREATE TABLE activity_events (
    id UUID NOT NULL,
    organization_id UUID NOT NULL,
    actor_id UUID NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    resource_type VARCHAR(20) NOT NULL,
    resource_id UUID NOT NULL,
    metadata JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_activity_events PRIMARY KEY (id),
    CONSTRAINT fk_activity_events_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id) ON DELETE RESTRICT,
    CONSTRAINT fk_activity_events_actor
        FOREIGN KEY (actor_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT ck_activity_events_event_type
        CHECK (event_type IN (
            'PROJECT_CREATED',
            'PROJECT_UPDATED',
            'TASK_CREATED',
            'TASK_UPDATED',
            'TASK_STATUS_CHANGED',
            'TASK_ASSIGNED',
            'TASK_REASSIGNED',
            'TASK_UNASSIGNED',
            'WORKSPACE_RENAMED'
        )),
    CONSTRAINT ck_activity_events_resource_type
        CHECK (resource_type IN ('WORKSPACE', 'PROJECT', 'TASK')),
    CONSTRAINT ck_activity_events_metadata_object
        CHECK (metadata IS NULL OR jsonb_typeof(metadata) = 'object')
);

CREATE INDEX ix_activity_events_organization_timeline
    ON activity_events (organization_id, created_at DESC, id DESC);
