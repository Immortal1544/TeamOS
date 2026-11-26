ALTER TABLE organizations
    DROP CONSTRAINT uq_organizations_slug;

ALTER TABLE organizations
    ADD CONSTRAINT ck_organizations_slug_format
        CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$');

CREATE UNIQUE INDEX ux_organizations_slug_lower
    ON organizations (LOWER(slug));
