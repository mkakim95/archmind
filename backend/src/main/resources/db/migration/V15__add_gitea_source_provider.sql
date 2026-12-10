-- Allow Gitea repositories to be registered, tracked, and indexed alongside
-- existing source hosting providers.
ALTER TABLE source_repository
    DROP CONSTRAINT ck_source_repository_provider;

ALTER TABLE source_repository
    ADD CONSTRAINT ck_source_repository_provider
        CHECK (provider IN ('GITLAB', 'GITHUB', 'GITEA'));

ALTER TABLE indexing_job
    DROP CONSTRAINT ck_indexing_job_provider;

ALTER TABLE indexing_job
    ADD CONSTRAINT ck_indexing_job_provider
        CHECK (provider IN ('GITLAB', 'GITHUB', 'GITEA'));

ALTER TABLE service_catalog
    DROP CONSTRAINT ck_service_catalog_provider;

ALTER TABLE service_catalog
    ADD CONSTRAINT ck_service_catalog_provider
        CHECK (provider IN ('GITLAB', 'GITHUB', 'GITEA'));
