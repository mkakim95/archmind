package kz.kazdream.archmind.indexing.application;

import java.util.UUID;

/** Another worker or a newer revision owns the job. No terminal transition is allowed. */
public final class IndexingLeaseLostException extends IllegalStateException {
    public IndexingLeaseLostException(UUID jobId) {
        super("No active indexing lease for job " + jobId);
    }
}
