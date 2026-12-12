package kz.kazdream.archmind.servicecatalog.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import kz.kazdream.archmind.source.domain.SourceProvider;

public interface ServiceCatalogRepository {

    CatalogServiceConfiguration create(CatalogServiceConfiguration configuration);

    void lockForUpdate(CatalogServiceConfiguration previous, boolean sourceChanged);

    CatalogServiceConfiguration update(
            CatalogServiceConfiguration previous, CatalogServiceConfiguration configuration);

    boolean deleteById(UUID serviceId);

    boolean recordIndexingStatus(
            UUID jobId,
            UUID serviceId,
            UUID branchId,
            IndexingStatus status,
            String commitSha,
            java.time.Instant recordedAt);

    record Attempt(String status, String commit) {}

    Optional<UUID> publishedCommitId(UUID serviceId);

    Optional<Attempt> latestAttempt(UUID serviceId);

    Optional<CatalogServiceConfiguration> findById(UUID serviceId);

    List<CatalogServiceConfiguration> findAll();

    boolean existsByServiceKey(String serviceKey, UUID excludedServiceId);

    boolean existsByProviderProject(
            SourceProvider provider, long providerProjectId, UUID excludedServiceId);

    Optional<CatalogServiceConfiguration> findActive(
            SourceProvider provider, long providerProjectId, String indexedBranch);
}
