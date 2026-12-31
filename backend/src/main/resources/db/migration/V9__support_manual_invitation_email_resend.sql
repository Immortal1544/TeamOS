ALTER TABLE invitation_email_outbox
    ADD COLUMN delivery_generation INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN attempts_in_delivery_generation INTEGER NOT NULL DEFAULT 0;

UPDATE invitation_email_outbox
SET attempts_in_delivery_generation = attempt_count;

ALTER TABLE invitation_email_outbox
    ADD CONSTRAINT ck_invitation_email_outbox_delivery_generation
        CHECK (delivery_generation >= 0),
    ADD CONSTRAINT ck_invitation_email_outbox_attempts_in_delivery_generation
        CHECK (
            attempts_in_delivery_generation >= 0
            AND attempts_in_delivery_generation <= attempt_count
        );
