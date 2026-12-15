ALTER TABLE invitation_email_outbox
    DROP CONSTRAINT ck_invitation_email_outbox_status,
    DROP CONSTRAINT ck_invitation_email_outbox_lease,
    DROP CONSTRAINT ck_invitation_email_outbox_token_material;

ALTER TABLE invitation_email_outbox
    ADD CONSTRAINT ck_invitation_email_outbox_status
        CHECK (status IN ('QUEUED', 'PROCESSING', 'RETRY', 'SENT', 'FAILED', 'CANCELLED')),
    ADD CONSTRAINT ck_invitation_email_outbox_lease
        CHECK ((status = 'PROCESSING') = (lease_expires_at IS NOT NULL)),
    ADD CONSTRAINT ck_invitation_email_outbox_token_material
        CHECK (
            (status = 'SENT'
                AND token_ciphertext IS NULL
                AND encryption_nonce IS NULL
                AND encryption_key_id IS NULL
                AND provider_message_id IS NOT NULL)
            OR
            (status = 'CANCELLED'
                AND token_ciphertext IS NULL
                AND encryption_nonce IS NULL
                AND encryption_key_id IS NULL)
            OR
            (status NOT IN ('SENT', 'CANCELLED')
                AND token_ciphertext IS NOT NULL
                AND octet_length(token_ciphertext) >= 16
                AND encryption_nonce IS NOT NULL
                AND octet_length(encryption_nonce) = 12
                AND encryption_key_id IS NOT NULL
                AND BTRIM(encryption_key_id) <> '')
        );
