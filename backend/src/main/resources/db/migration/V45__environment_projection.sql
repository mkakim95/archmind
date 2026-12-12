CREATE TABLE environment_work (
    environment text PRIMARY KEY, requested text NOT NULL, token uuid, lease_until timestamptz,
    attempts int NOT NULL DEFAULT 0, retry_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE environment_revision (
    digest text PRIMARY KEY, environment text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
    coverage jsonb NOT NULL, UNIQUE(environment,digest)
);
CREATE TABLE environment_current (
    environment text PRIMARY KEY, digest text NOT NULL,
    FOREIGN KEY(environment,digest) REFERENCES environment_revision(environment,digest)
);
CREATE TABLE environment_input (
    digest text REFERENCES environment_revision ON DELETE CASCADE,
    repository_id uuid NOT NULL, branch_id uuid NOT NULL, commit_sha git_commit_sha NOT NULL,
    generation bigint NOT NULL, PRIMARY KEY(digest,repository_id,commit_sha),
    FOREIGN KEY(repository_id,commit_sha) REFERENCES repository_commit(repository_id,commit_sha)
);
CREATE TABLE environment_edge (
    digest text REFERENCES environment_revision ON DELETE CASCADE, ordinal int NOT NULL,
    service_id uuid NOT NULL, property text NOT NULL, destination text NOT NULL,
    PRIMARY KEY(digest,ordinal)
);
CREATE TABLE environment_origin (
    digest text, ordinal int, position int, repository_id uuid NOT NULL, commit_sha git_commit_sha NOT NULL,
    path text NOT NULL, start_line int NOT NULL CHECK(start_line>0), end_line int NOT NULL CHECK(end_line>=start_line),
    analyzer text NOT NULL, version text NOT NULL, PRIMARY KEY(digest,ordinal,position),
    FOREIGN KEY(digest,ordinal) REFERENCES environment_edge ON DELETE CASCADE,
    FOREIGN KEY(digest,repository_id,commit_sha) REFERENCES environment_input ON DELETE CASCADE
);
CREATE TABLE environment_turn (
    id uuid PRIMARY KEY, session_id uuid NOT NULL, environment text NOT NULL, digest text NOT NULL,
    service_id uuid NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY(environment,digest) REFERENCES environment_revision(environment,digest)
);
CREATE INDEX environment_turn_digest ON environment_turn(digest);
CREATE INDEX environment_turn_session ON environment_turn(session_id);
