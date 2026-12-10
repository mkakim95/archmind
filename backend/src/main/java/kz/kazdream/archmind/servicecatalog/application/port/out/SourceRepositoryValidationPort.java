package kz.kazdream.archmind.servicecatalog.application.port.out;

import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.source.domain.SourceProvider;

/**
 * The repository provider boundary implements this contract to resolve a
 * repository URL to its provider-side identity and to validate that project and
 * branch access is available for a catalog-owned service configuration.
 */
public interface SourceRepositoryValidationPort {

    RepositoryValidationResult validate(CatalogServiceReference service);

    /** Resolves the provider's own numeric project id for a repository URL. */
    ProjectResolution resolve(SourceProvider provider, String repositoryUrl);

    enum ValidationStatus {
        ACCESSIBLE,
        PROJECT_NOT_FOUND,
        BRANCH_NOT_FOUND,
        REPOSITORY_MISMATCH,
        ACCESS_DENIED,
        PROVIDER_UNAVAILABLE,
        RATE_LIMITED,
        TRANSIENT_FAILURE
    }

    record RepositoryValidationResult(
            ValidationStatus status, String reason, boolean retryable) {

        public RepositoryValidationResult {
            if (status == null) {
                throw new IllegalArgumentException("status must not be null");
            }
            reason = reason == null ? "" : reason;
        }

        public boolean accessible() {
            return status == ValidationStatus.ACCESSIBLE;
        }

        public static RepositoryValidationResult success(String providerName) {
            return new RepositoryValidationResult(
                    ValidationStatus.ACCESSIBLE, providerName + " project and branch are accessible", false);
        }
    }

    record ProjectResolution(
            long projectId, ValidationStatus status, String reason, boolean retryable) {

        public ProjectResolution {
            if (status == null) {
                throw new IllegalArgumentException("status must not be null");
            }
            reason = reason == null ? "" : reason;
        }

        public boolean resolved() {
            return status == ValidationStatus.ACCESSIBLE && projectId > 0;
        }

        public static ProjectResolution success(long projectId) {
            if (projectId <= 0) {
                return new ProjectResolution(
                        0L,
                        ValidationStatus.REPOSITORY_MISMATCH,
                        "The provider did not return a project identifier",
                        false);
            }
            return new ProjectResolution(projectId, ValidationStatus.ACCESSIBLE, "", false);
        }

        public static ProjectResolution failure(
                ValidationStatus status, String reason, boolean retryable) {
            return new ProjectResolution(0L, status, reason, retryable);
        }

        public RepositoryValidationResult asValidationResult() {
            return new RepositoryValidationResult(status, reason, retryable);
        }
    }
}
