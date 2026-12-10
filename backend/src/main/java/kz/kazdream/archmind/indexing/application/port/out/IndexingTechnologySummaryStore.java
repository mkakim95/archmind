package kz.kazdream.archmind.indexing.application.port.out;

import java.time.Instant;
import kz.kazdream.archmind.indexing.domain.IndexingJob;

public interface IndexingTechnologySummaryStore {

    /**
     * Snapshots the dominant active file observations against this immutable
     * indexed commit. Catalog publication happens only if the job later
     * completes successfully.
     */
    void recordTechnologySummary(IndexingJob job, Instant detectedAt);
}
