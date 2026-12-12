package kz.kazdream.archmind.retrieval.application;

import java.util.List;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionReadResult;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelPort;
import kz.kazdream.archmind.retrieval.application.port.out.ArchitecturePathQueryPort;
import kz.kazdream.archmind.retrieval.application.port.out.ProjectionFactQueryPort;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalResponse;

final class HybridRetrievalServiceTestBuilder {

    private final RetrievalQueryPort queries;
    private final EmbeddingModelPort embeddingModel;
    private final EmbeddingProperties embeddingProperties;
    private ProjectionFactQueryPort projectionFacts = projectionNotBuilt();
    private ArchitecturePathQueryPort paths = pathsNotBuilt();

    HybridRetrievalServiceTestBuilder(
            RetrievalQueryPort queries,
            EmbeddingModelPort embeddingModel,
            EmbeddingProperties embeddingProperties) {
        this.queries = queries;
        this.embeddingModel = embeddingModel;
        this.embeddingProperties = embeddingProperties;
    }

    HybridRetrievalServiceTestBuilder withProjectionFacts(ProjectionFactQueryPort projectionFacts) {
        this.projectionFacts = projectionFacts;
        return this;
    }

    HybridRetrievalServiceTestBuilder withPaths(ArchitecturePathQueryPort paths) {
        this.paths = paths;
        return this;
    }

    HybridRetrievalService build() {
        return new HybridRetrievalService(
                queries,
                embeddingModel,
                embeddingProperties,
                RetrievalIntentRegistry.defaults(),
                projectionFacts,
                paths,
                new RetrievalSnapshot());
    }

    private static ProjectionFactQueryPort projectionNotBuilt() {
        return (intent, serviceIds, limit) ->
                new ProjectionReadResult<>(ProjectionAvailability.NOT_BUILT, List.of());
    }

    private static ArchitecturePathQueryPort pathsNotBuilt() {
        return request -> new PathRetrievalResponse(
                ProjectionAvailability.NOT_BUILT,
                PathAvailability.NOT_BUILT,
                List.of());
    }
}
