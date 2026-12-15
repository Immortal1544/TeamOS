CREATE TABLE organization_invitations (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    invited_by_user_id UUID NOT NULL,
    email_normalized VARCHAR(320) NOT NULL,
    role VARCHAR(20) NOT NULL DEFAULT 'MEMBER',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    token_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    accepted_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_organization_invitations_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id) ON DELETE RESTRICT,
    CONSTRAINT fk_organization_invitations_invited_by_user
        FOREIGN KEY (invited_by_user_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT uq_organization_invitations_token_hash UNIQUE (token_hash),
    CONSTRAINT ck_organization_invitations_role
        CHECK (role = 'MEMBER'),
    CONSTRAINT ck_organization_invitations_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'REVOKED', 'EXPIRED')),
    CONSTRAINT ck_organization_invitations_email_normalized
        CHECK (email_normalized <> '' AND email_normalized = LOWER(BTRIM(email_normalized))),
    CONSTRAINT ck_organization_invitations_token_hash
        CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_organization_invitations_lifecycle_timestamps
        CHECK (
            (status IN ('PENDING', 'EXPIRED') AND accepted_at IS NULL AND revoked_at IS NULL)
            OR (status = 'ACCEPTED' AND accepted_at IS NOT NULL AND revoked_at IS NULL)
            OR (status = 'REVOKED' AND accepted_at IS NULL AND revoked_at IS NOT NULL)
        )
);

CREATE INDEX ix_organization_invitations_organization_status_created
    ON organization_invitations (organization_id, status, created_at DESC);

CREATE UNIQUE INDEX uq_organization_invitations_pending_organization_email
    ON organization_invitations (organization_id, email_normalized)
    WHERE status = 'PENDING';
