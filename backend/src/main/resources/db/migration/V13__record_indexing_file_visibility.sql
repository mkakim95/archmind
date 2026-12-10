-- A job already reports what it did with the files it indexed. It does not report the files it
-- never opened, nor the context pass it spends before the first counter moves, so a run looks
-- stalled at zero and an index far smaller than the repository has nothing to explain it.
ALTER TABLE indexing_job
    ADD COLUMN excluded_files INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN context_total_files INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN context_read_files INTEGER NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_indexing_job_file_visibility
        CHECK (
            excluded_files >= 0
            AND context_total_files >= 0
            AND context_read_files >= 0
            AND context_read_files <= context_total_files
        );
