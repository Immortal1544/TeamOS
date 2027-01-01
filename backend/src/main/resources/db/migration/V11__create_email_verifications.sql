CREATE TABLE email_verifications (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    issue_reason VARCHAR(20) NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    issued_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    invalidated_at TIMESTAMPTZ,
    status VARCHAR(20) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    lease_expires_at TIMESTAMPTZ,
    provider_message_id VARCHAR(255),
    token_ciphertext BYTEA,
    encryption_nonce BYTEA,
    encryption_key_id VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_email_verifications_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT uq_email_verifications_token_hash UNIQUE (token_hash),
    CONSTRAINT ck_email_verifications_token_hash
        CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_email_verifications_issue_reason
        CHECK (issue_reason IN ('REGISTRATION', 'RESEND')),
    CONSTRAINT ck_email_verifications_status
        CHECK (status IN ('QUEUED', 'PROCESSING', 'RETRY', 'SENT', 'FAILED', 'CANCELLED')),
    CONSTRAINT ck_email_verifications_expiry
        CHECK (expires_at > issued_at),
    CONSTRAINT ck_email_verifications_closed_once
        CHECK (consumed_at IS NULL OR invalidated_at IS NULL),
    CONSTRAINT ck_email_verifications_consumed_before_expiry
        CHECK (consumed_at IS NULL OR consumed_at < expires_at),
    CONSTRAINT ck_email_verifications_closed_not_active
        CHECK (status IN ('SENT', 'FAILED', 'CANCELLED')
               OR (consumed_at IS NULL AND invalidated_at IS NULL)),
    CONSTRAINT ck_email_verifications_cancelled_is_closed
        CHECK (status <> 'CANCELLED'
               OR consumed_at IS NOT NULL OR invalidated_at IS NOT NULL),
    CONSTRAINT ck_email_verifications_attempt_count
        CHECK (attempt_count >= 0),
    CONSTRAINT ck_email_verifications_lease
        CHECK ((status = 'PROCESSING') = (lease_expires_at IS NOT NULL)),
    CONSTRAINT ck_email_verifications_provider_message
        CHECK ((status = 'SENT') = (provider_message_id IS NOT NULL)),
    CONSTRAINT ck_email_verifications_token_material
        CHECK (
            (status IN ('QUEUED', 'PROCESSING', 'RETRY')
                AND token_ciphertext IS NOT NULL
                AND octet_length(token_ciphertext) >= 16
                AND encryption_nonce IS NOT NULL
                AND octet_length(encryption_nonce) = 12
                AND encryption_key_id IS NOT NULL
                AND BTRIM(encryption_key_id) <> '')
            OR
            (status IN ('SENT', 'FAILED', 'CANCELLED')
                AND token_ciphertext IS NULL
                AND encryption_nonce IS NULL
                AND encryption_key_id IS NULL)
        )
);

-- A row is live until it is consumed or invalidated, whatever its delivery status or expiry.
CREATE UNIQUE INDEX uq_email_verifications_live_user
    ON email_verifications (user_id)
    WHERE consumed_at IS NULL AND invalidated_at IS NULL;

CREATE INDEX ix_email_verifications_user_issued
    ON email_verifications (user_id, issued_at DESC);

CREATE INDEX ix_email_verifications_ready
    ON email_verifications (next_attempt_at, issued_at, id)
    WHERE status IN ('QUEUED', 'RETRY');

CREATE INDEX ix_email_verifications_expired_lease
    ON email_verifications (lease_expires_at)
    WHERE status = 'PROCESSING';

CREATE INDEX ix_email_verifications_live_expiry
    ON email_verifications (expires_at)
    WHERE consumed_at IS NULL AND invalidated_at IS NULL;

CREATE INDEX ix_email_verifications_key_usage
    ON email_verifications (encryption_key_id)
    WHERE token_ciphertext IS NOT NULL;
