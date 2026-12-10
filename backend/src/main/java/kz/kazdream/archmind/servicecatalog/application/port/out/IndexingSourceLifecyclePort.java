package kz.kazdream.archmind.servicecatalog.application.port.out;

import java.time.Instant;
import java.util.UUID;

/**
 * Coordinates indexing state when a catalog service changes its indexed source.
 *
 * <p>Calls participate in the catalog application's transaction after the
 * current source and branch have been locked.
 */
public interface IndexingSourceLifecyclePort {

    boolean hasActiveJobs(UUID branchId);

    void supersedeQueuedJobs(UUID branchId, Instant supersededAt);

    void retireIndexedFiles(UUID serviceId, UUID repositoryId, Instant retiredAt);
}
