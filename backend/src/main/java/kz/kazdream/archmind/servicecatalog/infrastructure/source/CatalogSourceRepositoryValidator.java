package kz.kazdream.archmind.servicecatalog.infrastructure.source;

import java.util.List;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.source.application.SourceRepositoryClients;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceLinkFormats;
import kz.kazdream.archmind.source.domain.SourceProject;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.stereotype.Component;

/** Validates a catalog registration against the repository its provider hosts. */
@Component
public class CatalogSourceRepositoryValidator implements SourceRepositoryValidationPort {

    private final SourceRepositoryClients clients;

    public CatalogSourceRepositoryValidator(SourceRepositoryClients clients) {
        this.clients = clients;
    }

    @Override
    public RepositoryValidationResult validate(CatalogServiceReference service) {
        SourceProvider provider = service.provider();
        RepositoryCoordinates configured = new RepositoryCoordinates(
                provider, service.providerProjectId(), service.repositoryUrl());
        try {
            SourceRepositoryClient client = clients.forProvider(provider);
            SourceProject project = client.getProject(configured);
            if (configured.resolved() && project.id() != configured.projectId()) {
                return mismatch(provider);
            }
            String configuredIdentity = SourceLinkFormats.repositoryIdentity(service.repositoryUrl());
            List<String> projectIdentities = List.of(
                    SourceLinkFormats.repositoryIdentity(project.webUrl()),
                    SourceLinkFormats.repositoryIdentity(project.httpRepositoryUrl()),
                    SourceLinkFormats.repositoryIdentity(project.sshRepositoryUrl()));
            if (!projectIdentities.contains(configuredIdentity)) {
                return mismatch(provider);
            }
            client.getBranch(
                    new RepositoryCoordinates(provider, project.id(), service.repositoryUrl()),
                    service.indexedBranch());
            return RepositoryValidationResult.success(provider.displayName());
        } catch (SourceClientException exception) {
            Failure failure = classify(provider, exception);
            return new RepositoryValidationResult(failure.status(), failure.reason(), failure.retryable());
        } catch (IllegalArgumentException exception) {
            return mismatch(provider);
        }
    }

    @Override
    public ProjectResolution resolve(SourceProvider provider, String repositoryUrl) {
        try {
            SourceProject project = clients
                    .forProvider(provider)
                    .getProject(RepositoryCoordinates.unresolved(provider, repositoryUrl));
            return ProjectResolution.success(project.id());
        } catch (SourceClientException exception) {
            Failure failure = classify(provider, exception);
            return ProjectResolution.failure(failure.status(), failure.reason(), failure.retryable());
        } catch (IllegalArgumentException exception) {
            return ProjectResolution.failure(
                    ValidationStatus.REPOSITORY_MISMATCH,
                    "repositoryUrl does not identify a " + provider.displayName() + " repository",
                    false);
        }
    }

    private static RepositoryValidationResult mismatch(SourceProvider provider) {
        return new RepositoryValidationResult(
                ValidationStatus.REPOSITORY_MISMATCH,
                "repositoryUrl does not identify the configured " + provider.displayName() + " project",
                false);
    }

    private static Failure classify(SourceProvider provider, SourceClientException exception) {
        String name = provider.displayName();
        return switch (exception.failureType()) {
            case PROJECT_NOT_FOUND -> new Failure(
                    ValidationStatus.PROJECT_NOT_FOUND, name + " project was not found", false);
            case BRANCH_NOT_FOUND -> new Failure(
                    ValidationStatus.BRANCH_NOT_FOUND, name + " branch was not found", false);
            case ACCESS_DENIED -> new Failure(
                    ValidationStatus.ACCESS_DENIED, name + " access was denied", false);
            case PROVIDER_UNAVAILABLE -> new Failure(
                    ValidationStatus.PROVIDER_UNAVAILABLE, name + " access is not configured", false);
            case ADMISSION_DELAY, RATE_LIMITED -> new Failure(
                    ValidationStatus.RATE_LIMITED, name + " rate limit was reached", true);
            case TRANSIENT_FAILURE -> new Failure(
                    ValidationStatus.TRANSIENT_FAILURE, name + " is temporarily unavailable", true);
            case MALFORMED_RESPONSE -> new Failure(
                    ValidationStatus.TRANSIENT_FAILURE, name + " returned an unverifiable response", true);
            default -> new Failure(
                    ValidationStatus.TRANSIENT_FAILURE,
                    name + " validation could not be completed",
                    exception.retryable());
        };
    }

    private record Failure(ValidationStatus status, String reason, boolean retryable) {}
}
