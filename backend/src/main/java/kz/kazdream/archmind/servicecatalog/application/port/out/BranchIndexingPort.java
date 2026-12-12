package kz.kazdream.archmind.servicecatalog.application.port.out;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;

/** Provider reads happen during preparation. Acceptance joins the caller's receipt transaction. */
public interface BranchIndexingPort {
    record InitialIndex(String sha, Supplier<UUID> accept) {}
    InitialIndex prepareInitial(CatalogServiceReference service);
    record Observation(UUID repositoryId, UUID branchId, String sha, Instant sampledAt) {}
    Observation reconcile(CatalogServiceReference service);
}
