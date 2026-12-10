package kz.kazdream.archmind.servicecatalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class CatalogServiceConfigurationTest {

    private static final Instant NOW = Instant.parse("2026-07-21T10:00:00Z");
    private static final String FIRST_SHA = "a".repeat(40);

    @Test
    void normalizesRegistrationIdentifiers() {
        CatalogServiceConfiguration configuration = CatalogServiceConfiguration.register(
                "  Order   Service ",
                "GITLAB",
                "HTTPS://GITLAB.EXAMPLE.COM/team/orders.git/",
                101,
                "refs/heads/main",
                null,
                true,
                NOW);

        assertThat(configuration.name()).isEqualTo("Order Service");
        assertThat(configuration.serviceKey()).isEqualTo("order service");
        assertThat(configuration.repositoryUrl())
                .isEqualTo("https://gitlab.example.com/team/orders.git");
        assertThat(configuration.indexedBranch()).isEqualTo("main");
        assertThat(configuration.detectedTechnology())
                .isEqualTo(DetectedTechnologyProfile.empty());
        assertThat(configuration.lastIndexingStatus()).isEqualTo(IndexingStatus.NOT_INDEXED);
    }

    @Test
    void rejectsCredentialsEmbeddedInHttpRepositoryUrls() {
        assertThatThrownBy(() -> CatalogServiceConfiguration.register(
                        "Orders",
                        "GITLAB",
                        "https://secret-token@gitlab.example.com/team/orders.git",
                        101,
                        "main",
                        null,
                        true,
                        NOW))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("must not contain credentials");
    }

    @Test
    void changingBranchKeepsServiceIdentityAndInvalidatesTheOldIndexingReadModel() {
        CatalogServiceConfiguration registered = detectedConfiguration();

        CatalogServiceConfiguration updated = registered.reconfigure(
                registered.name(),
                registered.provider().name(),
                registered.repositoryUrl(),
                registered.providerProjectId(),
                "release/2.0",
                null,
                false,
                NOW.plusSeconds(20));

        assertThat(updated.id()).isEqualTo(registered.id());
        assertThat(updated.repositoryId()).isEqualTo(registered.repositoryId());
        assertThat(updated.indexedBranchId()).isNotEqualTo(registered.indexedBranchId());
        assertThat(updated.detectedTechnology().isEmpty()).isTrue();
        assertThat(updated.lastIndexedCommit()).isNull();
        assertThat(updated.lastIndexingStatus()).isEqualTo(IndexingStatus.NOT_INDEXED);
        assertThat(updated.availableForAutomaticIndexing()).isFalse();
    }

    @Test
    void onlySuccessfulIndexingAdvancesLastIndexedCommit() {
        CatalogServiceConfiguration succeeded =
                configuration().recordIndexingStatus(IndexingStatus.SUCCEEDED, FIRST_SHA, NOW.plusSeconds(1));

        CatalogServiceConfiguration failed = succeeded.recordIndexingStatus(
                IndexingStatus.FAILED, "b".repeat(40), NOW.plusSeconds(2));

        assertThat(failed.lastIndexedCommit()).isEqualTo(FIRST_SHA);
        assertThat(failed.lastIndexingStatus()).isEqualTo(IndexingStatus.FAILED);
        assertThatThrownBy(() -> failed.recordIndexingStatus(
                        IndexingStatus.SUCCEEDED, null, NOW.plusSeconds(3)))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("requires commitSha");
    }

    @Test
    void changingTheProviderProjectCreatesANewRepositoryIdentity() {
        CatalogServiceConfiguration registered = detectedConfiguration();

        CatalogServiceConfiguration changed = registered.reconfigure(
                registered.name(),
                registered.provider().name(),
                "https://gitlab.example.com/team/orders-v2.git",
                202,
                "main",
                null,
                true,
                NOW.plusSeconds(2));

        assertThat(changed.id()).isEqualTo(registered.id());
        assertThat(changed.repositoryId()).isNotEqualTo(registered.repositoryId());
        assertThat(changed.indexedBranchId()).isNotEqualTo(registered.indexedBranchId());
        assertThat(changed.detectedTechnology().isEmpty()).isTrue();
        assertThat(changed.lastIndexedCommit()).isNull();
        assertThat(changed.lastIndexingStatus()).isEqualTo(IndexingStatus.NOT_INDEXED);
    }

    @Test
    void changingRepositoryUrlCreatesANewRepositoryIdentityForImmutableCitations() {
        CatalogServiceConfiguration registered = detectedConfiguration();

        CatalogServiceConfiguration changed = registered.reconfigure(
                registered.name(),
                registered.provider().name(),
                "https://gitlab.example.com/renamed/orders.git",
                registered.providerProjectId(),
                registered.indexedBranch(),
                null,
                false,
                NOW.plusSeconds(2));

        assertThat(changed.repositoryId()).isNotEqualTo(registered.repositoryId());
        assertThat(changed.indexedBranchId()).isNotEqualTo(registered.indexedBranchId());
        assertThat(changed.detectedTechnology().isEmpty()).isTrue();
        assertThat(changed.lastIndexedCommit()).isNull();
        assertThat(changed.lastIndexingStatus()).isEqualTo(IndexingStatus.NOT_INDEXED);
    }

    @Test
    void catalogOnlyEditsPreserveDetectedTechnologyProvenance() {
        CatalogServiceConfiguration registered = detectedConfiguration();

        CatalogServiceConfiguration changed = registered.reconfigure(
                "Orders API",
                registered.provider().name(),
                registered.repositoryUrl(),
                registered.providerProjectId(),
                registered.indexedBranch(),
                null,
                false,
                NOW.plusSeconds(2));

        assertThat(changed.detectedTechnology()).isSameAs(registered.detectedTechnology());
        assertThat(changed.lastIndexedCommit()).isEqualTo(FIRST_SHA);
        assertThat(changed.lastIndexingStatus()).isEqualTo(IndexingStatus.SUCCEEDED);
    }

    @Test
    void validatesDetectedTechnologyValuesAndCommitProvenance() {
        assertThatThrownBy(() ->
                        new DetectedTechnologyProfile("Java", null, null, null, null))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("require detectedAtCommit");
        assertThatThrownBy(() ->
                        new DetectedTechnologyProfile(" ".repeat(2), null, null, null, FIRST_SHA))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("language must not be blank");
        assertThatThrownBy(() ->
                        new DetectedTechnologyProfile("x".repeat(256), null, null, null, FIRST_SHA))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("at most 255 characters");
        assertThatThrownBy(() ->
                        new DetectedTechnologyProfile(null, null, "4.1.0", null, FIRST_SHA))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("frameworkVersion requires framework");

        DetectedTechnologyProfile profile = new DetectedTechnologyProfile(
                " Java ", "Spring Boot", "4.1.0", "Maven", FIRST_SHA.toUpperCase());

        assertThat(profile.language()).isEqualTo("Java");
        assertThat(profile.detectedAtCommit()).isEqualTo(FIRST_SHA);
    }

    private static CatalogServiceConfiguration configuration() {
        return CatalogServiceConfiguration.register(
                "Orders",
                "GITLAB",
                "https://gitlab.example.com/team/orders.git",
                101,
                "main",
                null,
                true,
                NOW);
    }

    private static CatalogServiceConfiguration detectedConfiguration() {
        CatalogServiceConfiguration registered = configuration();
        return new CatalogServiceConfiguration(
                registered.id(),
                registered.repositoryId(),
                registered.indexedBranchId(),
                registered.serviceKey(),
                registered.name(),
                registered.provider(),
                registered.repositoryUrl(),
                registered.providerProjectId(),
                registered.indexedBranch(),
                null,
                new DetectedTechnologyProfile(
                        "Java", "Spring Boot", "4.1.0", "Maven", FIRST_SHA),
                registered.active(),
                FIRST_SHA,
                IndexingStatus.SUCCEEDED,
                registered.createdAt(),
                registered.updatedAt());
    }
}
