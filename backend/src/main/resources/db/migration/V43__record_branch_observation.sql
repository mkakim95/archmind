ALTER TABLE branch_head_check
    ADD COLUMN observed_repository_id uuid,
    ADD COLUMN observed_branch_id uuid,
    ADD COLUMN observed_sha git_commit_sha,
    ADD COLUMN observed_at timestamptz,
    ADD CONSTRAINT complete_branch_observation CHECK (
        num_nonnulls(observed_repository_id, observed_branch_id, observed_sha, observed_at) IN (0, 4)
    );
