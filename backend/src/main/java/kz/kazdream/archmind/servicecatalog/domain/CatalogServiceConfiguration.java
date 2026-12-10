package kz.kazdream.archmind.servicecatalog.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import kz.kazdream.archmind.source.domain.SourceProvider;

/**
 * @param groupId the catalog group the service is listed under, or {@code null}
 *     when the service is not grouped
 */
public record CatalogServiceConfiguration(
        UUID id,
        UUID repositoryId,
        UUID indexedBranchId,
        String serviceKey,
        String name,
        SourceProvider provider,
        String repositoryUrl,
        long providerProjectId,
        String indexedBranch,
        UUID groupId,
        DetectedTechnologyProfile detectedTechnology,
        boolean active,
        String lastIndexedCommit,
        IndexingStatus lastIndexingStatus,
        Instant createdAt,
        Instant updatedAt) {

    public CatalogServiceConfiguration {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(repositoryId, "repositoryId must not be null");
        Objects.requireNonNull(indexedBranchId, "indexedBranchId must not be null");
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(detectedTechnology, "detectedTechnology must not be null");
        Objects.requireNonNull(lastIndexingStatus, "lastIndexingStatus must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public static CatalogServiceConfiguration register(
            String name,
            String provider,
            String repositoryUrl,
            long providerProjectId,
            String indexedBranch,
            UUID groupId,
            boolean active,
            Instant now) {
        String normalizedName = CatalogNormalization.serviceName(name);
        return new CatalogServiceConfiguration(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                CatalogNormalization.serviceKey(normalizedName),
                normalizedName,
                CatalogNormalization.provider(provider),
                CatalogNormalization.repositoryUrl(repositoryUrl),
                CatalogNormalization.providerProjectId(providerProjectId),
                CatalogNormalization.branch(indexedBranch),
                groupId,
                DetectedTechnologyProfile.empty(),
                active,
                null,
                IndexingStatus.NOT_INDEXED,
                Objects.requireNonNull(now, "now must not be null"),
                now);
    }

    public CatalogServiceConfiguration reconfigure(
            String name,
            String provider,
            String repositoryUrl,
            long providerProjectId,
            String indexedBranch,
            UUID groupId,
            boolean active,
            Instant now) {
        String normalizedBranch = CatalogNormalization.branch(indexedBranch);
        String normalizedName = CatalogNormalization.serviceName(name);
        SourceProvider normalizedProvider = CatalogNormalization.provider(provider);
        String normalizedRepositoryUrl = CatalogNormalization.repositoryUrl(repositoryUrl);
        long normalizedProjectId = CatalogNormalization.providerProjectId(providerProjectId);
        boolean repositoryChanged = this.provider != normalizedProvider
                || this.providerProjectId != normalizedProjectId
                || !this.repositoryUrl.equals(normalizedRepositoryUrl);
        boolean sourceChanged = repositoryChanged || !this.indexedBranch.equals(normalizedBranch);
        UUID newRepositoryId = repositoryChanged ? UUID.randomUUID() : repositoryId;
        UUID newBranchId = repositoryChanged || !this.indexedBranch.equals(normalizedBranch)
                ? UUID.randomUUID()
                : indexedBranchId;
        return new CatalogServiceConfiguration(
                id,
                newRepositoryId,
                newBranchId,
                CatalogNormalization.serviceKey(normalizedName),
                normalizedName,
                normalizedProvider,
                normalizedRepositoryUrl,
                normalizedProjectId,
                normalizedBranch,
                groupId,
                sourceChanged ? DetectedTechnologyProfile.empty() : detectedTechnology,
                active,
                sourceChanged ? null : lastIndexedCommit,
                sourceChanged ? IndexingStatus.NOT_INDEXED : lastIndexingStatus,
                createdAt,
                Objects.requireNonNull(now, "now must not be null"));
    }

    public CatalogServiceConfiguration changeActivation(boolean active, Instant now) {
        return new CatalogServiceConfiguration(
                id,
                repositoryId,
                indexedBranchId,
                serviceKey,
                name,
                provider,
                repositoryUrl,
                providerProjectId,
                indexedBranch,
                groupId,
                detectedTechnology,
                active,
                lastIndexedCommit,
                lastIndexingStatus,
                createdAt,
                Objects.requireNonNull(now, "now must not be null"));
    }

    public CatalogServiceConfiguration recordIndexingStatus(
            IndexingStatus status, String commitSha, Instant now) {
        Objects.requireNonNull(status, "status must not be null");
        if (status == IndexingStatus.NOT_INDEXED) {
            throw new CatalogValidationException(
                    "INVALID_INDEXING_STATUS", "Indexing modules cannot reset a service to NOT_INDEXED");
        }
        String normalizedCommit = commitSha == null ? null : CatalogNormalization.commitSha(commitSha);
        if (status == IndexingStatus.SUCCEEDED && normalizedCommit == null) {
            throw new CatalogValidationException(
                    "INVALID_INDEXING_STATUS", "A successful indexing status requires commitSha");
        }
        return new CatalogServiceConfiguration(
                id,
                repositoryId,
                indexedBranchId,
                serviceKey,
                name,
                provider,
                repositoryUrl,
                providerProjectId,
                indexedBranch,
                groupId,
                detectedTechnology,
                active,
                status == IndexingStatus.SUCCEEDED ? normalizedCommit : lastIndexedCommit,
                status,
                createdAt,
                Objects.requireNonNull(now, "now must not be null"));
    }

    public boolean availableForAutomaticIndexing() {
        return active;
    }

    public static String normalizeBranchIdentifier(String value) {
        return CatalogNormalization.branch(value);
    }

    public static String normalizeRepositoryUrl(String value) {
        return CatalogNormalization.repositoryUrl(value);
    }

    public static SourceProvider normalizeProvider(String value) {
        return CatalogNormalization.provider(value);
    }
}
