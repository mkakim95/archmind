package kz.kazdream.archmind.servicecatalog.application;

import java.time.Instant;
import java.util.UUID;

/**
 * @param groupId the catalog group the service is listed under, or {@code null}
 *     when the service is ungrouped
 * @param groupPath materialized slug path of that group, for listings that show
 *     the full group trail
 */
public record ServiceCatalogView(
        UUID id,
        String name,
        String provider,
        String repositoryUrl,
        long providerProjectId,
        String indexedBranch,
        UUID groupId,
        String groupPath,
        String language,
        String framework,
        String frameworkVersion,
        String buildTool,
        boolean active,
        boolean automaticIndexingAvailable,
        String lastIndexedCommit,
        String lastIndexingStatus,
        String architectureProjectionStatus,
        String architectureProjectionCommit,
        Instant createdAt,
        Instant updatedAt) {

    public ServiceCatalogView(
            UUID id,
            String name,
            String provider,
            String repositoryUrl,
            long providerProjectId,
            String indexedBranch,
            UUID groupId,
            String groupPath,
            String language,
            String framework,
            String frameworkVersion,
            String buildTool,
            boolean active,
            boolean automaticIndexingAvailable,
            String lastIndexedCommit,
            String lastIndexingStatus,
            Instant createdAt,
            Instant updatedAt) {
        this(
                id, name, provider, repositoryUrl, providerProjectId, indexedBranch,
                groupId, groupPath, language, framework, frameworkVersion, buildTool,
                active, automaticIndexingAvailable, lastIndexedCommit, lastIndexingStatus,
                null, null, createdAt, updatedAt);
    }
}
