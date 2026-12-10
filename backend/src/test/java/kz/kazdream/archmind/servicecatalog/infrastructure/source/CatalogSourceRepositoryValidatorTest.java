package kz.kazdream.archmind.servicecatalog.infrastructure.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort.ValidationStatus;
import kz.kazdream.archmind.source.application.SourceRepositoryClients;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceBranch;
import kz.kazdream.archmind.source.domain.SourceProject;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.Test;

class CatalogSourceRepositoryValidatorTest {

    @Test
    void validatesProjectIdentityAndConfiguredBranch() {
        SourceRepositoryClient client = client(SourceProvider.GITLAB);
        when(client.getProject(any())).thenReturn(gitLabProject());
        when(client.getBranch(any(), eq("main")))
                .thenReturn(new SourceBranch("main", "a".repeat(40)));

        var result = validator(client).validate(reference(
                SourceProvider.GITLAB, "git@gitlab.example.com:team/orders.git", 101));

        assertThat(result.status()).isEqualTo(ValidationStatus.ACCESSIBLE);
        assertThat(result.accessible()).isTrue();
    }

    @Test
    void validatesGitHubRepositoriesThroughTheirOwnAdapter() {
        SourceRepositoryClient client = client(SourceProvider.GITHUB);
        when(client.getProject(any())).thenReturn(gitHubProject());
        when(client.getBranch(any(), eq("main")))
                .thenReturn(new SourceBranch("main", "a".repeat(40)));

        var result = validator(client).validate(reference(
                SourceProvider.GITHUB, "https://github.com/acme/orders.git", 42));

        assertThat(result.status()).isEqualTo(ValidationStatus.ACCESSIBLE);
    }

    @Test
    void validatesAndResolvesGiteaRepositoriesThroughTheirOwnAdapter() {
        SourceRepositoryClient client = client(SourceProvider.GITEA);
        when(client.getProject(any())).thenReturn(giteaProject());
        when(client.getBranch(any(), eq("main")))
                .thenReturn(new SourceBranch("main", "a".repeat(40)));

        var validator = validator(client);
        var resolution = validator.resolve(SourceProvider.GITEA, "https://gitea.example.com/acme/orders.git");
        var validation = validator.validate(reference(
                SourceProvider.GITEA, "https://gitea.example.com/acme/orders.git", 77));

        assertThat(resolution.resolved()).isTrue();
        assertThat(resolution.projectId()).isEqualTo(77);
        assertThat(validation.status()).isEqualTo(ValidationStatus.ACCESSIBLE);
    }

    @Test
    void reportsRepositoryMismatchWithoutCheckingTheBranch() {
        SourceRepositoryClient client = client(SourceProvider.GITLAB);
        when(client.getProject(any())).thenReturn(gitLabProject());

        var result = validator(client).validate(reference(
                SourceProvider.GITLAB, "https://gitlab.example.com/team/other.git", 101));

        assertThat(result.status()).isEqualTo(ValidationStatus.REPOSITORY_MISMATCH);
        assertThat(result.retryable()).isFalse();
    }

    @Test
    void reportsRepositoryMismatchWhenTheConfiguredProjectIdIsForeign() {
        SourceRepositoryClient client = client(SourceProvider.GITLAB);
        when(client.getProject(any())).thenReturn(gitLabProject());

        var result = validator(client).validate(reference(
                SourceProvider.GITLAB, "https://gitlab.example.com/team/orders.git", 999));

        assertThat(result.status()).isEqualTo(ValidationStatus.REPOSITORY_MISMATCH);
    }

    @Test
    void reportsUnconfiguredProvidersInsteadOfFailingTheRequest() {
        SourceRepositoryClient client = client(SourceProvider.GITLAB);

        var result = validator(client).validate(reference(
                SourceProvider.GITHUB, "https://github.com/acme/orders.git", 42));

        assertThat(result.status()).isEqualTo(ValidationStatus.PROVIDER_UNAVAILABLE);
        assertThat(result.retryable()).isFalse();
    }

    @Test
    void preservesPermanentAndRetryableFailureClasses() {
        SourceRepositoryClient client = client(SourceProvider.GITLAB);
        when(client.getProject(any()))
                .thenThrow(new SourceClientException(
                        SourceFailureType.PROJECT_NOT_FOUND, "provider detail"))
                .thenThrow(new SourceClientException(
                        SourceFailureType.RATE_LIMITED, "provider detail"));
        CatalogSourceRepositoryValidator validator = validator(client);

        var missing = validator.validate(
                reference(SourceProvider.GITLAB, "https://gitlab.example.com/team/orders.git", 101));
        var limited = validator.validate(
                reference(SourceProvider.GITLAB, "https://gitlab.example.com/team/orders.git", 101));

        assertThat(missing.status()).isEqualTo(ValidationStatus.PROJECT_NOT_FOUND);
        assertThat(missing.retryable()).isFalse();
        assertThat(limited.status()).isEqualTo(ValidationStatus.RATE_LIMITED);
        assertThat(limited.retryable()).isTrue();
        assertThat(limited.reason()).doesNotContain("provider detail");
    }

    @Test
    void resolvesTheProviderProjectIdFromTheRepositoryUrl() {
        SourceRepositoryClient client = client(SourceProvider.GITHUB);
        when(client.getProject(RepositoryCoordinates.unresolved(
                        SourceProvider.GITHUB, "https://github.com/acme/orders.git")))
                .thenReturn(gitHubProject());

        var resolution = validator(client)
                .resolve(SourceProvider.GITHUB, "https://github.com/acme/orders.git");

        assertThat(resolution.resolved()).isTrue();
        assertThat(resolution.projectId()).isEqualTo(42);
    }

    @Test
    void reportsResolutionFailuresWithoutInventingAProjectId() {
        SourceRepositoryClient client = client(SourceProvider.GITHUB);
        when(client.getProject(any()))
                .thenThrow(new SourceClientException(
                        SourceFailureType.PROJECT_NOT_FOUND, "provider detail"));

        var resolution = validator(client)
                .resolve(SourceProvider.GITHUB, "https://github.com/acme/missing.git");

        assertThat(resolution.resolved()).isFalse();
        assertThat(resolution.projectId()).isZero();
        assertThat(resolution.status()).isEqualTo(ValidationStatus.PROJECT_NOT_FOUND);
    }

    private static CatalogSourceRepositoryValidator validator(SourceRepositoryClient client) {
        return new CatalogSourceRepositoryValidator(new SourceRepositoryClients(List.of(client)));
    }

    private static SourceRepositoryClient client(SourceProvider provider) {
        SourceRepositoryClient client = mock(SourceRepositoryClient.class);
        when(client.provider()).thenReturn(provider);
        return client;
    }

    private static SourceProject gitLabProject() {
        return new SourceProject(
                101,
                "https://gitlab.example.com/team/orders",
                "https://gitlab.example.com/team/orders.git",
                "git@gitlab.example.com:team/orders.git");
    }

    private static SourceProject gitHubProject() {
        return new SourceProject(
                42,
                "https://github.com/acme/orders",
                "https://github.com/acme/orders.git",
                "git@github.com:acme/orders.git");
    }

    private static SourceProject giteaProject() {
        return new SourceProject(
                77,
                "https://gitea.example.com/acme/orders",
                "https://gitea.example.com/acme/orders.git",
                "git@gitea.example.com:acme/orders.git");
    }

    private static CatalogServiceReference reference(
            SourceProvider provider, String repositoryUrl, long projectId) {
        return new CatalogServiceReference(
                UUID.fromString("10000000-0000-0000-0000-000000000001"),
                "Orders",
                provider,
                repositoryUrl,
                projectId,
                "main",
                true);
    }
}
