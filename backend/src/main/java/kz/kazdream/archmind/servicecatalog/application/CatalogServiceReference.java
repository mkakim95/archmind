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
        String lastIndexedCommit,
        UUID repositoryId,
        UUID indexedBranchId) {

    public CatalogServiceReference(UUID serviceId, String name, SourceProvider provider, String repositoryUrl,
            long providerProjectId, String indexedBranch, boolean active, String lastIndexedCommit) {
        this(serviceId, name, provider, repositoryUrl, providerProjectId, indexedBranch, active,
                lastIndexedCommit, null, null);
    }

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
