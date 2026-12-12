package kz.kazdream.archmind.servicecatalog.application;

import java.time.Clock;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogFrontierUpdateOutcome;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort.IndexingStatusUpdate;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.out.ChatHistoryLifecyclePort;
import kz.kazdream.archmind.servicecatalog.application.port.out.IndexingSourceLifecyclePort;
import kz.kazdream.archmind.servicecatalog.application.port.out.KnowledgeSourceLifecyclePort;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceCatalogRepository;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceGroupRepository;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort.ProjectResolution;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import kz.kazdream.archmind.servicecatalog.domain.ServiceGroup;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort.ProjectionStatus;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ServiceCatalogService
        implements ServiceCatalogUseCase, CatalogLookup, CatalogIndexingStatusPort {

    private final ServiceCatalogRepository repository;
    private final ServiceGroupRepository groups;
    private final SourceRepositoryValidationPort sourceValidation;
    private final ChatHistoryLifecyclePort chatHistoryLifecycle;
    private final IndexingSourceLifecyclePort indexingSourceLifecycle;
    private final KnowledgeSourceLifecyclePort knowledgeSourceLifecycle;
    private final ProjectionReadinessQueryPort projectionReadiness;
    private final EmbeddingCoverageStore embeddings;
    private final Clock clock;
    private final ArchitectureReconciliationRequestPort reconciliation;

    @Autowired
    public ServiceCatalogService(
            ServiceCatalogRepository repository,
            ServiceGroupRepository groups,
            SourceRepositoryValidationPort sourceValidation,
            ChatHistoryLifecyclePort chatHistoryLifecycle,
            IndexingSourceLifecyclePort indexingSourceLifecycle,
            KnowledgeSourceLifecyclePort knowledgeSourceLifecycle,
            ProjectionReadinessQueryPort projectionReadiness,
            EmbeddingCoverageStore embeddings,
            ArchitectureReconciliationRequestPort reconciliation,
            Clock clock) {
        this.repository = repository;
        this.groups = groups;
        this.sourceValidation = sourceValidation;
        this.chatHistoryLifecycle = chatHistoryLifecycle;
        this.indexingSourceLifecycle = indexingSourceLifecycle;
        this.knowledgeSourceLifecycle = knowledgeSourceLifecycle;
        this.projectionReadiness = projectionReadiness;
        this.embeddings = embeddings;
        this.clock = clock;
        this.reconciliation = reconciliation;
    }

    @Override
    public ServiceCatalogView register(RegisterServiceCommand command) {
        return registerValidated(validateRegistration(command));
    }

    record ValidatedRegistration(CatalogServiceConfiguration configuration) {}

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    ValidatedRegistration validateRegistration(RegisterServiceCommand command) {
        Instant now = clock.instant();
        long projectId = resolveProjectId(
                command.provider(), command.repositoryUrl(), command.providerProjectId());
        requiredGroupPath(command.groupId());
        CatalogServiceConfiguration configuration = CatalogServiceConfiguration.register(
                command.name(),
                command.provider(),
                command.repositoryUrl(),
                projectId,
                command.indexedBranch(),
                command.groupId(),
                command.active(),
                now);
        rejectDuplicates(configuration, null);
        validateSource(configuration);
        return new ValidatedRegistration(configuration);
    }

    ServiceCatalogView registerValidated(ValidatedRegistration validated) {
        var configuration = validated.configuration();
        String groupPath = requiredGroupPath(configuration.groupId());
        rejectDuplicates(configuration, null);
        CatalogServiceConfiguration created = repository.create(configuration);
        return view(created, groupPath, projectionReadiness.status(created.id()));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ServiceCatalogView> list() {
        Map<UUID, String> groupPaths = groups.findAll().stream()
                .collect(Collectors.toMap(ServiceGroup::id, ServiceGroup::path));
        List<CatalogServiceConfiguration> configurations = repository.findAll();
        Map<UUID, ProjectionStatus> projections = projectionReadiness.statuses(
                configurations.stream().map(CatalogServiceConfiguration::id).collect(Collectors.toSet()));
        return configurations.stream()
                .map(configuration -> view(
                        configuration,
                        groupPaths.get(configuration.groupId()),
                        projections.getOrDefault(
                                configuration.id(),
                                new ProjectionStatus(
                                        kz.kazdream.archmind.linking.domain.ProjectionAvailability.NOT_BUILT,
                                        null))))
                .toList();
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ServiceCatalogView get(UUID serviceId) {
        CatalogServiceConfiguration configuration = required(serviceId);
        return view(
                configuration,
                groupPath(configuration.groupId()),
                projectionReadiness.status(serviceId));
    }

    @Override
    public ServiceCatalogView update(UUID serviceId, UpdateServiceCommand command) {
        CatalogServiceConfiguration previous = required(serviceId);
        long projectId = resolveProjectId(
                command.provider(), command.repositoryUrl(), command.providerProjectId());
        String groupPath = requiredGroupPath(command.groupId());
        CatalogServiceConfiguration configuration = previous.reconfigure(
                command.name(),
                command.provider(),
                command.repositoryUrl(),
                projectId,
                command.indexedBranch(),
                command.groupId(),
                command.active(),
                clock.instant());
        boolean sourceChanged = sourceChanged(previous, configuration);
        if (sourceChanged && previous.active()) {
            throw CatalogConflictException.sourceChangeRequiresDeactivation();
        }
        rejectDuplicates(configuration, serviceId);
        if (sourceChanged) {
            validateSource(configuration);
        }
        CatalogServiceConfiguration updated = persistUpdate(previous, configuration);
        return view(updated, groupPath, projectionReadiness.status(serviceId));
    }

    @Override
    public ServiceCatalogView changeActivation(UUID serviceId, boolean active) {
        CatalogServiceConfiguration previous = required(serviceId);
        CatalogServiceConfiguration configuration =
                persistUpdate(previous, previous.changeActivation(active, clock.instant()));
        return view(
                configuration,
                groupPath(configuration.groupId()),
                projectionReadiness.status(serviceId));
    }

    @Override
    public void remove(UUID serviceId) {
        if (serviceId == null) {
            throw new CatalogNotFoundException(serviceId);
        }
        chatHistoryLifecycle.deleteForService(serviceId);
        if (!repository.deleteById(serviceId)) {
            throw new CatalogNotFoundException(serviceId);
        }
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ServiceIndexingStatusView getIndexingStatus(UUID serviceId) {
        return statusView(required(serviceId), projectionReadiness.status(serviceId), embeddings.coverage(serviceId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CatalogServiceReference> findActiveService(
            SourceProvider provider, long providerProjectId, String branch) {
        String normalizedBranch = CatalogServiceConfiguration.normalizeBranchIdentifier(branch);
        return repository
                .findActive(provider, providerProjectId, normalizedBranch)
                .map(ServiceCatalogService::reference);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CatalogServiceReference> findService(UUID serviceId) {
        if (serviceId == null) {
            return Optional.empty();
        }
        return repository.findById(serviceId).map(ServiceCatalogService::reference);
    }

    @Override
    public CatalogFrontierUpdateOutcome record(IndexingStatusUpdate update) {
        boolean applied = repository.recordIndexingStatus(
                update.jobId(),
                update.serviceId(),
                update.branchId(),
                update.status(),
                update.commitSha(),
                clock.instant());
        return applied
                ? CatalogFrontierUpdateOutcome.APPLIED_TO_FRONTIER
                : CatalogFrontierUpdateOutcome.IGNORED_AS_STALE;
    }

    private CatalogServiceConfiguration required(UUID serviceId) {
        if (serviceId == null) {
            throw new CatalogNotFoundException(null);
        }
        return repository.findById(serviceId).orElseThrow(() -> new CatalogNotFoundException(serviceId));
    }

    /**
     * Uses the supplied project id when the operator knows it, and otherwise asks
     * the provider for the id that belongs to the configured repository URL.
     */
    private long resolveProjectId(String provider, String repositoryUrl, Long suppliedProjectId) {
        if (suppliedProjectId != null) {
            return suppliedProjectId;
        }
        SourceProvider sourceProvider = CatalogServiceConfiguration.normalizeProvider(provider);
        String normalizedUrl = CatalogServiceConfiguration.normalizeRepositoryUrl(repositoryUrl);
        ProjectResolution resolution = sourceValidation.resolve(sourceProvider, normalizedUrl);
        if (!resolution.resolved()) {
            throw new CatalogRepositoryValidationException(resolution.asValidationResult());
        }
        return resolution.projectId();
    }

    /** Rejects an unknown group before the service reaches the repository. */
    private String requiredGroupPath(UUID groupId) {
        if (groupId == null) {
            return null;
        }
        return groups.findById(groupId)
                .map(ServiceGroup::path)
                .orElseThrow(() -> new CatalogGroupNotFoundException(groupId));
    }

    private String groupPath(UUID groupId) {
        if (groupId == null) {
            return null;
        }
        return groups.findById(groupId).map(ServiceGroup::path).orElse(null);
    }

    private void rejectDuplicates(CatalogServiceConfiguration configuration, UUID excludedServiceId) {
        if (repository.existsByServiceKey(configuration.serviceKey(), excludedServiceId)) {
            throw new CatalogConflictException(
                    "DUPLICATE_SERVICE_NAME", "A service with this name is already registered");
        }
        if (repository.existsByProviderProject(
                configuration.provider(), configuration.providerProjectId(), excludedServiceId)) {
            throw new CatalogConflictException(
                    "DUPLICATE_SOURCE_PROJECT",
                    "This " + configuration.provider().displayName() + " project is already registered");
        }
    }

    private void validateSource(CatalogServiceConfiguration configuration) {
        var result = sourceValidation.validate(reference(configuration));
        if (!result.accessible()) {
            throw new CatalogRepositoryValidationException(result);
        }
    }

    private CatalogServiceConfiguration persistUpdate(
            CatalogServiceConfiguration previous, CatalogServiceConfiguration configuration) {
        boolean sourceChanged = sourceChanged(previous, configuration);
        repository.lockForUpdate(previous, sourceChanged);
        if (sourceChanged) {
            if (indexingSourceLifecycle.hasActiveJobs(previous.indexedBranchId())) {
                throw new CatalogConflictException(
                        "INDEXING_IN_PROGRESS",
                        "The indexed source cannot be changed while an indexing job is active");
            }
            indexingSourceLifecycle.supersedeQueuedJobs(
                    previous.indexedBranchId(), configuration.updatedAt());
            knowledgeSourceLifecycle.retireRepository(
                    previous.id(), previous.repositoryId(), configuration.updatedAt());
            indexingSourceLifecycle.retireIndexedFiles(
                    previous.id(), previous.repositoryId(), configuration.updatedAt());
        }
        var updated = repository.update(previous, configuration);
        if (sourceChanged || previous.active() != updated.active()) {
            if (updated.active()) {
                repository.publishedCommitId(updated.id()).ifPresent(commit ->
                        reconciliation.request(updated.id(), commit, "SOURCE_REACTIVATED"));
            }
            reconciliation.requestAffectedBy(updated.id(), "SOURCE_AVAILABILITY_CHANGED");
        }
        return updated;
    }

    private static boolean sourceChanged(
            CatalogServiceConfiguration previous, CatalogServiceConfiguration configuration) {
        return previous.provider() != configuration.provider()
                || previous.providerProjectId() != configuration.providerProjectId()
                || !previous.repositoryUrl().equals(configuration.repositoryUrl())
                || !previous.indexedBranch().equals(configuration.indexedBranch());
    }

    private static ServiceCatalogView view(
            CatalogServiceConfiguration configuration,
            String groupPath,
            ProjectionStatus projection) {
        return new ServiceCatalogView(
                configuration.id(),
                configuration.name(),
                configuration.provider().name(),
                configuration.repositoryUrl(),
                configuration.providerProjectId(),
                configuration.indexedBranch(),
                configuration.groupId(),
                groupPath,
                configuration.detectedTechnology().language(),
                configuration.detectedTechnology().framework(),
                configuration.detectedTechnology().frameworkVersion(),
                configuration.detectedTechnology().buildTool(),
                configuration.active(),
                configuration.availableForAutomaticIndexing(),
                configuration.lastIndexedCommit(),
                configuration.lastIndexingStatus().name(),
                projection.availability().name(),
                projection.indexedCommitSha(),
                configuration.createdAt(),
                configuration.updatedAt());
    }

    private ServiceIndexingStatusView statusView(
            CatalogServiceConfiguration configuration,
            ProjectionStatus projection,
            EmbeddingCoverageStore.Coverage coverage) {
        var attempt = repository.latestAttempt(configuration.id()).orElse(null);
        return new ServiceIndexingStatusView(
                configuration.id(),
                configuration.active(),
                configuration.availableForAutomaticIndexing(),
                configuration.detectedTechnology().language(),
                configuration.detectedTechnology().framework(),
                configuration.detectedTechnology().frameworkVersion(),
                configuration.detectedTechnology().buildTool(),
                configuration.lastIndexedCommit(),
                configuration.lastIndexingStatus().name(),
                attempt == null ? null : attempt.status(),
                attempt == null ? null : attempt.commit(),
                projection.availability().name(),
                projection.indexedCommitSha(),
                coverage,
                configuration.updatedAt());
    }

    private static CatalogServiceReference reference(CatalogServiceConfiguration configuration) {
        return new CatalogServiceReference(
                configuration.id(),
                configuration.name(),
                configuration.provider(),
                configuration.repositoryUrl(),
                configuration.providerProjectId(),
                configuration.indexedBranch(),
                configuration.active(),
                configuration.lastIndexedCommit(),
                configuration.repositoryId(),
                configuration.indexedBranchId());
    }
}
