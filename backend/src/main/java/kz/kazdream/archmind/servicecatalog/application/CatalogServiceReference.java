package kz.kazdream.archmind.servicecatalog.application;

import java.util.UUID;
import kz.kazdream.archmind.source.domain.SourceProvider;

public record CatalogServiceReference(
        UUID serviceId,
        String name,
        SourceProvider provider,
        String repositoryUrl,
        long providerProjectId,
        String indexedBranch,
        boolean active,
        String lastIndexedCommit) {

    public CatalogServiceReference(
            UUID serviceId,
            String name,
            SourceProvider provider,
            String repositoryUrl,
            long providerProjectId,
            String indexedBranch,
            boolean active) {
        this(
                serviceId,
                name,
                provider,
                repositoryUrl,
                providerProjectId,
                indexedBranch,
                active,
                null);
    }
}
