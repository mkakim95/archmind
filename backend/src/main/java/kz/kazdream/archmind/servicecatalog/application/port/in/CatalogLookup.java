package kz.kazdream.archmind.servicecatalog.application.port.in;

import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.source.domain.SourceProvider;

/** In-process lookup used by the repository provider webhook and indexing modules. */
public interface CatalogLookup {

    Optional<CatalogServiceReference> findActiveService(
            SourceProvider provider, long providerProjectId, String branch);

    Optional<CatalogServiceReference> findService(UUID serviceId);
}
