package kz.kazdream.archmind.support;

import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.source.domain.SourceProvider;

/**
 * Test stub that accepts every configured repository, so storage-level tests do
 * not depend on a reachable provider API.
 */
public class AcceptingSourceValidation implements SourceRepositoryValidationPort {

    private final long resolvedProjectId;

    public AcceptingSourceValidation() {
        this(101);
    }

    public AcceptingSourceValidation(long resolvedProjectId) {
        this.resolvedProjectId = resolvedProjectId;
    }

    @Override
    public RepositoryValidationResult validate(CatalogServiceReference service) {
        return RepositoryValidationResult.success(service.provider().displayName());
    }

    @Override
    public ProjectResolution resolve(SourceProvider provider, String repositoryUrl) {
        return ProjectResolution.success(resolvedProjectId);
    }
}
