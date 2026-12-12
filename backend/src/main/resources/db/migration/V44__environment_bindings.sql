CREATE TABLE environment_binding (
    id uuid PRIMARY KEY,
    environment varchar(63) NOT NULL,
    application_service_id uuid NOT NULL,
    application_repository_id uuid NOT NULL,
    deployment_service_id uuid NOT NULL,
    deployment_repository_id uuid NOT NULL,
    capability varchar(64) NOT NULL,
    selectors jsonb NOT NULL CHECK (jsonb_typeof(selectors) = 'object' AND octet_length(selectors::text) <= 16384),
    configuration_digest varchar(64) NOT NULL CHECK (configuration_digest ~ '^[a-f0-9]{64}$'),
    UNIQUE (application_service_id, environment),
    CHECK (application_service_id <> deployment_service_id),
    FOREIGN KEY (application_repository_id, application_service_id)
        REFERENCES source_repository(id, service_id) ON DELETE CASCADE,
    FOREIGN KEY (deployment_repository_id, deployment_service_id)
        REFERENCES source_repository(id, service_id) ON DELETE CASCADE
);
