package kz.kazdream.archmind.servicecatalog.application;

import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore;
import kz.kazdream.archmind.servicecatalog.application.port.out.ChatHistoryLifecyclePort;
import kz.kazdream.archmind.servicecatalog.application.port.out.IndexingSourceLifecyclePort;
import kz.kazdream.archmind.servicecatalog.application.port.out.KnowledgeSourceLifecyclePort;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceCatalogRepository;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceGroupRepository;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;

final class ServiceCatalogServiceTestBuilder {

    private final ServiceCatalogRepository repository;
    private final ServiceGroupRepository groups;
    private final SourceRepositoryValidationPort sourceValidation;
    private final ChatHistoryLifecyclePort chatHistoryLifecycle;
    private final IndexingSourceLifecyclePort indexingSourceLifecycle;
    private final KnowledgeSourceLifecyclePort knowledgeSourceLifecycle;
    private ProjectionReadinessQueryPort projectionReadiness = projectionNotBuilt();
    private Clock clock = Clock.systemUTC();

    ServiceCatalogServiceTestBuilder(
            ServiceCatalogRepository repository,
            ServiceGroupRepository groups,
            SourceRepositoryValidationPort sourceValidation,
            ChatHistoryLifecyclePort chatHistoryLifecycle,
            IndexingSourceLifecyclePort indexingSourceLifecycle,
            KnowledgeSourceLifecyclePort knowledgeSourceLifecycle) {
        this.repository = repository;
        this.groups = groups;
        this.sourceValidation = sourceValidation;
        this.chatHistoryLifecycle = chatHistoryLifecycle;
        this.indexingSourceLifecycle = indexingSourceLifecycle;
        this.knowledgeSourceLifecycle = knowledgeSourceLifecycle;
    }

    ServiceCatalogServiceTestBuilder withClock(Clock clock) {
        this.clock = clock;
        return this;
    }

    ServiceCatalogService build() {
        return new ServiceCatalogService(
                repository,
                groups,
                sourceValidation,
                chatHistoryLifecycle,
                indexingSourceLifecycle,
                knowledgeSourceLifecycle,
                projectionReadiness,
                org.mockito.Mockito.mock(EmbeddingCoverageStore.class),
                kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort.noop(),
                clock);
    }

    private static ProjectionReadinessQueryPort projectionNotBuilt() {
        return new ProjectionReadinessQueryPort() {
            @Override
            public ProjectionAvailability aggregate(Set<UUID> selectedServiceIds) {
                return ProjectionAvailability.NOT_BUILT;
            }

            @Override
            public Map<UUID, ProjectionStatus> statuses(Set<UUID> serviceIds) {
                return Map.of();
            }
        };
    }
}
