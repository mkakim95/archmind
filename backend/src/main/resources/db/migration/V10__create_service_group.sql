CREATE TABLE service_group (
    id UUID PRIMARY KEY,
    parent_group_id UUID,
    slug VARCHAR(200) NOT NULL,
    name VARCHAR(255) NOT NULL,
    path VARCHAR(2100) NOT NULL,
    depth SMALLINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_service_group_parent
        FOREIGN KEY (parent_group_id)
        REFERENCES service_group (id)
        ON DELETE RESTRICT,
    CONSTRAINT uq_service_group_path
        UNIQUE (path),
    CONSTRAINT ck_service_group_not_own_parent
        CHECK (parent_group_id IS NULL OR parent_group_id <> id),
    CONSTRAINT ck_service_group_name_not_blank
        CHECK (btrim(name) <> ''),
    CONSTRAINT ck_service_group_slug
        CHECK (
            btrim(slug) <> ''
            AND slug = lower(slug)
            AND slug !~ '[/[:space:]]'
        ),
    CONSTRAINT ck_service_group_depth
        CHECK (depth BETWEEN 0 AND 9),
    CONSTRAINT ck_service_group_root_is_top_level
        CHECK ((parent_group_id IS NULL) = (depth = 0)),
    CONSTRAINT ck_service_group_path_ends_with_slug
        CHECK (
            CASE
                WHEN depth = 0 THEN path = slug
                ELSE right(path, length(slug) + 1) = '/' || slug
            END
        )
);

COMMENT ON COLUMN service_group.path IS
    'Materialized slug path from the root group, used for ordering and uniqueness.';

CREATE INDEX idx_service_group_parent_name
    ON service_group (parent_group_id, name);
