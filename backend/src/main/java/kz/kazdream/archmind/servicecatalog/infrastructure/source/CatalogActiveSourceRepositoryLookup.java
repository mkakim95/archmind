package kz.kazdream.archmind.servicecatalog.infrastructure.source;

import java.util.Optional;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.source.application.port.out.ActiveSourceRepositoryLookup;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.stereotype.Component;

/** Answers the source module's registration lookup from the service catalog. */
@Component
public class CatalogActiveSourceRepositoryLookup implements ActiveSourceRepositoryLookup {

    private final CatalogLookup catalog;

    public CatalogActiveSourceRepositoryLookup(CatalogLookup catalog) {
        this.catalog = catalog;
    }

    @Override
    public Optional<ActiveSourceRepository> findActiveRepository(
            SourceProvider provider, long providerProjectId, String branch) {
        return catalog.findActiveService(provider, providerProjectId, branch)
                .map(CatalogActiveSourceRepositoryLookup::activeRepository);
    }

    private static ActiveSourceRepository activeRepository(CatalogServiceReference service) {
        return new ActiveSourceRepository(service.serviceId(), service.repositoryUrl());
    }
}
