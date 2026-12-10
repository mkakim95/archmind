package kz.kazdream.archmind.servicecatalog.application;

import java.util.UUID;

/**
 * @param providerProjectId the provider's own numeric project id, or {@code null}
 *     to resolve it from {@code repositoryUrl} during registration
 * @param groupId the catalog group to list the service under, or {@code null} to
 *     leave it ungrouped
 */
public record RegisterServiceCommand(
        String name,
        String provider,
        String repositoryUrl,
        Long providerProjectId,
        String indexedBranch,
        UUID groupId,
        boolean active) {}
