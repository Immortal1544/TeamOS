CREATE TABLE invitation_email_outbox (
    id UUID PRIMARY KEY,
    invitation_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'QUEUED',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    lease_expires_at TIMESTAMPTZ,
    provider_message_id VARCHAR(255),
    token_ciphertext BYTEA,
    encryption_nonce BYTEA,
    encryption_key_id VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_invitation_email_outbox_invitation
        FOREIGN KEY (invitation_id)
        REFERENCES organization_invitations (id)
        ON DELETE RESTRICT,
    CONSTRAINT uq_invitation_email_outbox_invitation UNIQUE (invitation_id),
    CONSTRAINT ck_invitation_email_outbox_status
        CHECK (status IN ('QUEUED', 'PROCESSING', 'RETRY', 'SENT', 'FAILED')),
    CONSTRAINT ck_invitation_email_outbox_attempt_count
        CHECK (attempt_count >= 0),
    CONSTRAINT ck_invitation_email_outbox_lease
        CHECK ((status = 'PROCESSING') = (lease_expires_at IS NOT NULL)),
    CONSTRAINT ck_invitation_email_outbox_token_material
        CHECK (
            (status = 'SENT'
                AND token_ciphertext IS NULL
                AND encryption_nonce IS NULL
                AND encryption_key_id IS NULL
                AND provider_message_id IS NOT NULL)
            OR
            (status <> 'SENT'
                AND token_ciphertext IS NOT NULL
                AND octet_length(token_ciphertext) >= 16
                AND encryption_nonce IS NOT NULL
                AND octet_length(encryption_nonce) = 12
                AND encryption_key_id IS NOT NULL
                AND BTRIM(encryption_key_id) <> '')
        )
);

CREATE INDEX ix_invitation_email_outbox_ready
    ON invitation_email_outbox (next_attempt_at, created_at, id)
    WHERE status IN ('QUEUED', 'RETRY');

CREATE INDEX ix_invitation_email_outbox_expired_lease
    ON invitation_email_outbox (lease_expires_at)
    WHERE status = 'PROCESSING';
