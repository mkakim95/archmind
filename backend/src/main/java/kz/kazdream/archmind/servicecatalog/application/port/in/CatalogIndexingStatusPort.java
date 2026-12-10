package kz.kazdream.archmind.servicecatalog.application.port.in;

import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;

/** In-process contract through which indexing reports state to the catalog read model. */
public interface CatalogIndexingStatusPort {

    CatalogFrontierUpdateOutcome record(IndexingStatusUpdate update);

    record IndexingStatusUpdate(
            UUID jobId,
            UUID serviceId,
            UUID branchId,
            IndexingStatus status,
            String commitSha) {

        public IndexingStatusUpdate {
            if (jobId == null || serviceId == null || branchId == null || status == null) {
                throw new IllegalArgumentException("indexing status identity must not be null");
            }
            if (commitSha == null || !commitSha.matches("[0-9a-f]{40}([0-9a-f]{24})?")) {
                throw new IllegalArgumentException("commitSha must be a lowercase Git SHA");
            }
        }
    }
}
