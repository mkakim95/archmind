package kz.kazdream.archmind.servicecatalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.port.out.ChatHistoryLifecyclePort;
import kz.kazdream.archmind.servicecatalog.application.port.out.IndexingSourceLifecyclePort;
import kz.kazdream.archmind.servicecatalog.application.port.out.KnowledgeSourceLifecyclePort;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceCatalogRepository;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceGroupRepository;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort.ProjectResolution;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort.RepositoryValidationResult;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort.ValidationStatus;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.servicecatalog.domain.DetectedTechnologyProfile;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ServiceCatalogSourceValidationTest {

    private static final String COMMIT_SHA = "a".repeat(40);

    private ServiceCatalogRepository repository;
    private ServiceGroupRepository groups;
    private SourceRepositoryValidationPort validation;
    private ChatHistoryLifecyclePort chatHistoryLifecycle;
    private IndexingSourceLifecyclePort indexingSourceLifecycle;
    private KnowledgeSourceLifecyclePort knowledgeSourceLifecycle;
    private ServiceCatalogService catalog;

    @BeforeEach
    void setUp() {
        repository = mock(ServiceCatalogRepository.class);
        groups = mock(ServiceGroupRepository.class);
        validation = mock(SourceRepositoryValidationPort.class);
        chatHistoryLifecycle = mock(ChatHistoryLifecyclePort.class);
        indexingSourceLifecycle = mock(IndexingSourceLifecyclePort.class);
        knowledgeSourceLifecycle = mock(KnowledgeSourceLifecyclePort.class);
        catalog = new ServiceCatalogServiceTestBuilder(
                        repository,
                        groups,
                        validation,
                        chatHistoryLifecycle,
                        indexingSourceLifecycle,
                        knowledgeSourceLifecycle)
                .withClock(Clock.fixed(Instant.parse("2026-07-21T10:00:00Z"), ZoneOffset.UTC))
                .build();
        when(repository.existsByServiceKey(any(), any())).thenReturn(false);
        when(repository.existsByProviderProject(any(), anyLong(), any())).thenReturn(false);
        when(validation.validate(any())).thenReturn(RepositoryValidationResult.success("GitLab"));
        when(repository.create(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.update(any(), any())).thenAnswer(invocation -> invocation.getArgument(1));
    }

    @Test
    void validatesTheProviderBeforePersistingANewService() {
        ServiceCatalogView result = catalog.register(register());

        assertThat(result.provider()).isEqualTo("GITLAB");
        assertThat(result.providerProjectId()).isEqualTo(101);
        verify(validation).validate(any());
        verify(repository).create(any());
    }

    @Test
    void resolvesTheProjectIdFromTheRepositoryUrlWhenItIsNotSupplied() {
        when(validation.resolve(SourceProvider.GITHUB, "https://github.com/acme/orders"))
                .thenReturn(ProjectResolution.success(42));

        ServiceCatalogView result = catalog.register(new RegisterServiceCommand(
                "Orders",
                "GITHUB",
                "https://github.com/acme/orders",
                null,
                "main",
                null,
                true));

        assertThat(result.provider()).isEqualTo("GITHUB");
        assertThat(result.providerProjectId()).isEqualTo(42);
        assertThat(result.language()).isNull();
        assertThat(result.framework()).isNull();
        verify(validation).validate(any());
    }

    @Test
    void rejectsRegistrationWhenTheRepositoryUrlCannotBeResolved() {
        when(validation.resolve(any(), anyString()))
                .thenReturn(ProjectResolution.failure(
                        ValidationStatus.PROJECT_NOT_FOUND, "GitHub project was not found", false));

        assertThatThrownBy(() -> catalog.register(new RegisterServiceCommand(
                        "Orders",
                        "GITHUB",
                        "https://github.com/acme/missing",
                        null,
                        "main",
                        null,
                        true)))
                .isInstanceOfSatisfying(CatalogRepositoryValidationException.class, exception ->
                        assertThat(exception.code()).isEqualTo("SOURCE_PROJECT_NOT_FOUND"));

        verify(repository, never()).create(any());
    }

    @Test
    void rejectsPermanentAndTransientValidationFailuresBeforePersistence() {
        when(validation.validate(any()))
                .thenReturn(new RepositoryValidationResult(
                        ValidationStatus.BRANCH_NOT_FOUND,
                        "GitLab branch was not found",
                        false))
                .thenReturn(new RepositoryValidationResult(
                        ValidationStatus.RATE_LIMITED,
                        "GitLab rate limit was reached",
                        true));

        assertThatThrownBy(() -> catalog.register(register()))
                .isInstanceOfSatisfying(CatalogRepositoryValidationException.class, exception -> {
                    assertThat(exception.code()).isEqualTo("SOURCE_BRANCH_NOT_FOUND");
                    assertThat(exception.retryable()).isFalse();
                });
        assertThatThrownBy(() -> catalog.register(register()))
                .isInstanceOfSatisfying(CatalogRepositoryValidationException.class, exception -> {
                    assertThat(exception.code()).isEqualTo("SOURCE_RATE_LIMITED");
                    assertThat(exception.retryable()).isTrue();
                });

        verify(repository, never()).create(any());
    }

    @Test
    void doesNotRevalidateUnchangedSourceDuringCatalogOnlyEdits() {
        CatalogServiceConfiguration previous = configuration();
        when(repository.findById(previous.id())).thenReturn(Optional.of(previous));

        catalog.update(
                previous.id(),
                new UpdateServiceCommand(
                        "Orders API",
                        previous.provider().name(),
                        previous.repositoryUrl(),
                        previous.providerProjectId(),
                        previous.indexedBranch(),
                        null,
                        false));

        verify(validation, never()).validate(any());
        verify(repository).update(any(), any());
    }

    @Test
    void requiresDeactivationBeforeValidatingOrPersistingASourceChange() {
        CatalogServiceConfiguration previous = configuration();
        when(repository.findById(previous.id())).thenReturn(Optional.of(previous));

        assertThatThrownBy(() -> catalog.update(
                        previous.id(),
                        new UpdateServiceCommand(
                                previous.name(),
                                previous.provider().name(),
                                "https://gitlab.example.com/team/orders-v2.git",
                                previous.providerProjectId(),
                                previous.indexedBranch(),
                                null,
                                false)))
                .isInstanceOf(CatalogConflictException.class)
                .extracting("code")
                .isEqualTo("SOURCE_CHANGE_REQUIRES_DEACTIVATION");

        verify(validation, never()).validate(any());
        verify(repository, never()).update(any(), any());
    }

    @Test
    void treatsAProviderChangeAsASourceChange() {
        CatalogServiceConfiguration previous = configuration();
        when(repository.findById(previous.id())).thenReturn(Optional.of(previous));

        assertThatThrownBy(() -> catalog.update(
                        previous.id(),
                        new UpdateServiceCommand(
                                previous.name(),
                                "GITHUB",
                                "https://github.com/acme/orders.git",
                                previous.providerProjectId(),
                                previous.indexedBranch(),
                                null,
                                false)))
                .isInstanceOf(CatalogConflictException.class)
                .extracting("code")
                .isEqualTo("SOURCE_CHANGE_REQUIRES_DEACTIVATION");
    }

    @Test
    void mapsDetectedTechnologyToCatalogAndStatusViews() {
        CatalogServiceConfiguration detected = detectedConfiguration();
        when(repository.findById(detected.id())).thenReturn(Optional.of(detected));

        ServiceCatalogView service = catalog.get(detected.id());
        ServiceIndexingStatusView status = catalog.getIndexingStatus(detected.id());

        assertThat(service.language()).isEqualTo("Kotlin");
        assertThat(service.framework()).isEqualTo("Ktor");
        assertThat(service.frameworkVersion()).isEqualTo("3.1.2");
        assertThat(service.buildTool()).isEqualTo("Gradle");
        assertThat(status.language()).isEqualTo(service.language());
        assertThat(status.framework()).isEqualTo(service.framework());
        assertThat(status.frameworkVersion()).isEqualTo(service.frameworkVersion());
        assertThat(status.buildTool()).isEqualTo(service.buildTool());
    }

    @Test
    void removesOnlyAnExistingService() {
        CatalogServiceConfiguration configuration = configuration();
        when(repository.deleteById(configuration.id())).thenReturn(true);

        catalog.remove(configuration.id());

        verify(chatHistoryLifecycle).deleteForService(configuration.id());
        verify(repository).deleteById(configuration.id());

        UUID unknownId = UUID.randomUUID();
        assertThatThrownBy(() -> catalog.remove(unknownId))
                .isInstanceOf(CatalogNotFoundException.class);
    }

    private static RegisterServiceCommand register() {
        return new RegisterServiceCommand(
                "Orders",
                "GITLAB",
                "https://gitlab.example.com/team/orders.git",
                101L,
                "main",
                null,
                true);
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
                Instant.parse("2026-07-21T09:00:00Z"));
    }

    private static CatalogServiceConfiguration detectedConfiguration() {
        CatalogServiceConfiguration configuration = configuration();
        return new CatalogServiceConfiguration(
                configuration.id(),
                configuration.repositoryId(),
                configuration.indexedBranchId(),
                configuration.serviceKey(),
                configuration.name(),
                configuration.provider(),
                configuration.repositoryUrl(),
                configuration.providerProjectId(),
                configuration.indexedBranch(),
                null,
                new DetectedTechnologyProfile(
                        "Kotlin", "Ktor", "3.1.2", "Gradle", COMMIT_SHA),
                configuration.active(),
                COMMIT_SHA,
                IndexingStatus.SUCCEEDED,
                configuration.createdAt(),
                configuration.updatedAt());
    }
}
