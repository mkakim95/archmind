package kz.kazdream.archmind.indexing.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;

/** Durable recovery of runs left between analysis and publication by older workers. */
public interface LegacyIndexRecoveryStore {

    void quarantine(Instant now);

    Optional<String> unpublishedPredecessor(UUID serviceId);

    List<CatalogServiceReference> claimDue(Instant now, Instant retryAt);
}
