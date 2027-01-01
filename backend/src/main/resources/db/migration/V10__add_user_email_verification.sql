ALTER TABLE users
    ADD COLUMN email_verified_at TIMESTAMPTZ,
    ADD COLUMN email_verification_source VARCHAR(20);

-- Accounts that predate email verification are treated as verified.
-- New rows get no default and therefore start unverified.
UPDATE users
SET email_verified_at = CURRENT_TIMESTAMP,
    email_verification_source = 'GRANDFATHERED';

ALTER TABLE users
    ADD CONSTRAINT ck_users_email_verification_pair
        CHECK ((email_verified_at IS NULL) = (email_verification_source IS NULL)),
    ADD CONSTRAINT ck_users_email_verification_source
        CHECK (email_verification_source IN ('LINK', 'INVITATION', 'GRANDFATHERED'));
