CREATE TABLE service_catalog_entry (
    service_id UUID PRIMARY KEY,
    repository_id UUID NOT NULL,
    indexed_branch_id UUID NOT NULL,
    group_id UUID,
    provider VARCHAR(32) NOT NULL,
    provider_project_id BIGINT NOT NULL,
    language VARCHAR(255),
    framework VARCHAR(255),
    framework_version VARCHAR(255),
    build_tool VARCHAR(255),
    technology_profile_commit_id UUID,
    last_indexed_commit VARCHAR(64),
    last_indexing_status VARCHAR(32) NOT NULL DEFAULT 'NOT_INDEXED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_service_catalog_service
        FOREIGN KEY (service_id)
        REFERENCES registered_service (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_service_catalog_repository
        FOREIGN KEY (repository_id, service_id)
        REFERENCES source_repository (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_service_catalog_indexed_branch
        FOREIGN KEY (indexed_branch_id, repository_id)
        REFERENCES repository_branch (id, repository_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_service_catalog_group
        FOREIGN KEY (group_id)
        REFERENCES service_group (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_service_catalog_technology_profile_commit
        FOREIGN KEY (
            technology_profile_commit_id,
            service_id,
            repository_id,
            last_indexed_commit
        )
        REFERENCES indexed_commit (id, service_id, repository_id, commit_sha)
        ON DELETE CASCADE,
    CONSTRAINT uq_service_catalog_repository
        UNIQUE (repository_id),
    CONSTRAINT uq_service_catalog_indexed_branch
        UNIQUE (indexed_branch_id),
    CONSTRAINT uq_service_catalog_provider_project
        UNIQUE (provider, provider_project_id),
    CONSTRAINT ck_service_catalog_provider_project
        CHECK (provider_project_id > 0),
    CONSTRAINT ck_service_catalog_language_not_blank
        CHECK (language IS NULL OR btrim(language) <> ''),
    CONSTRAINT ck_service_catalog_framework_not_blank
        CHECK (framework IS NULL OR btrim(framework) <> ''),
    CONSTRAINT ck_service_catalog_framework_version_not_blank
        CHECK (framework_version IS NULL OR btrim(framework_version) <> ''),
    CONSTRAINT ck_service_catalog_build_tool_not_blank
        CHECK (build_tool IS NULL OR btrim(build_tool) <> ''),
    CONSTRAINT ck_service_catalog_framework_version_has_framework
        CHECK (framework_version IS NULL OR framework IS NOT NULL),
    CONSTRAINT ck_service_catalog_detected_technology_provenance
        CHECK (
            technology_profile_commit_id IS NOT NULL
            OR (
                language IS NULL
                AND framework IS NULL
                AND framework_version IS NULL
                AND build_tool IS NULL
            )
        ),
    CONSTRAINT ck_service_catalog_technology_profile_has_commit
        CHECK (
            technology_profile_commit_id IS NULL
            OR last_indexed_commit IS NOT NULL
        ),
    CONSTRAINT ck_service_catalog_last_indexed_commit
        CHECK (
            last_indexed_commit IS NULL
            OR last_indexed_commit ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'
        ),
    CONSTRAINT ck_service_catalog_last_indexing_status
        CHECK (
            last_indexing_status IN (
                'NOT_INDEXED', 'PENDING', 'RUNNING', 'EMBEDDING_PENDING',
                'SUCCEEDED', 'FAILED', 'CANCELLED'
            )
        ),
    CONSTRAINT ck_service_catalog_success_has_commit
        CHECK (
            last_indexing_status <> 'SUCCEEDED'
            OR last_indexed_commit IS NOT NULL
        ),
    CONSTRAINT ck_service_catalog_provider
        CHECK (provider IN ('GITLAB', 'GITHUB', 'GITEA'))
);

COMMENT ON COLUMN service_catalog_entry.technology_profile_commit_id IS
    'Indexed commit that grounds the currently published detected technology profile.';

COMMENT ON COLUMN service_catalog_entry.group_id IS
    'Optional catalog group; NULL keeps the service outside every group.';

CREATE INDEX idx_service_catalog_entry_group
    ON service_catalog_entry (group_id);
