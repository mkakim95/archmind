package kz.kazdream.archmind.retrieval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelException;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelPort;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionReadResult;
import kz.kazdream.archmind.retrieval.application.port.out.ArchitecturePathQueryPort;
import kz.kazdream.archmind.retrieval.application.port.out.ProjectionFactQueryPort;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalResponse;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.retrieval.domain.RetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class HybridRetrievalServiceTest {

    private static final UUID SERVICE_ID = UUID.randomUUID();
    private static final UUID REPOSITORY_ID = UUID.randomUUID();
    private static final UUID EVIDENCE_ID = UUID.randomUUID();

    @Test
    void routesExactConsumerQuestionDirectlyToStructuredFacts() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        EmbeddingModelPort model = mock(EmbeddingModelPort.class);
        RetrievalCandidate fact = candidate(
                "relation:1", RetrievalResultType.STRUCTURED_FACT, 1, "source consumes resource.changed");
        when(queries.findExactFacts(any(), any(), any(Integer.class))).thenReturn(List.of(fact));
        HybridRetrievalService service =
                new HybridRetrievalServiceTestBuilder(queries, model, properties(true)).build();

        var response = service.retrieve(RetrievalRequest.defaults(
                "Who consumes `resource.changed`?", Set.of(SERVICE_ID)));

        assertThat(response.directStructuredAnswer()).isTrue();
        assertThat(response.results()).singleElement()
                .satisfies(result -> assertThat(result.type()).isEqualTo(RetrievalResultType.STRUCTURED_FACT));
        ArgumentCaptor<StructuredFactIntent> intent = ArgumentCaptor.forClass(StructuredFactIntent.class);
        verify(queries).findExactFacts(intent.capture(), any(), any(Integer.class));
        assertThat(intent.getValue().kind()).isEqualTo(StructuredFactIntent.Kind.KAFKA_CONSUMER);
        assertThat(intent.getValue().identifier()).isEqualTo("resource.changed");
        verify(model, never()).embed(any());
        verify(queries, never()).searchText(any(), any(), any(Integer.class));
    }

    @Test
    void keepsLexicalContentAndEvidenceWhenQueryEmbeddingTimesOut() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        EmbeddingModelPort model = mock(EmbeddingModelPort.class);
        var chunk = candidate("chunk:1", RetrievalResultType.TEXT_MATCH, 0.8, "resource excerpt");
        when(queries.searchText(any(), any(), any(Integer.class))).thenReturn(List.of(chunk));
        when(model.embed(List.of("explain resource processing")))
                .thenThrow(new EmbeddingModelException("timeout", true));
        var service = new HybridRetrievalServiceTestBuilder(queries, model, properties(true)).build();

        var response = service.retrieve(RetrievalRequest.defaults("explain resource processing", Set.of(SERVICE_ID)));

        assertThat(response.results()).singleElement().satisfies(result -> {
            assertThat(result.type()).isEqualTo(RetrievalResultType.TEXT_MATCH);
            assertThat(result.content()).isEqualTo("resource excerpt");
            assertThat(result.evidence()).containsExactlyElementsOf(chunk.evidence());
        });
        verify(model).embed(List.of("explain resource processing"));
        verify(queries, never()).searchSemantic(any(), any(), any(Integer.class));
    }

    @Test
    void fusesTextAndSemanticChunksAndCapsContext() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        EmbeddingModelPort model = mock(EmbeddingModelPort.class);
        String longContent = "x".repeat(600);
        when(queries.findRelations(any(), any(), any(Integer.class))).thenReturn(List.of());
        when(queries.findNodes(any(), any(), any(Integer.class))).thenReturn(List.of());
        when(queries.searchText(any(), any(), any(Integer.class))).thenReturn(List.of(candidate(
                "chunk:1", RetrievalResultType.TEXT_MATCH, 0.8, longContent)));
        when(model.embed(any())).thenReturn(List.of(new float[768]));
        when(queries.searchSemantic(any(), any(), any(Integer.class))).thenReturn(List.of(candidate(
                "chunk:1", RetrievalResultType.SEMANTIC_MATCH, 0.9, longContent)));
        HybridRetrievalService service =
                new HybridRetrievalServiceTestBuilder(queries, model, properties(true)).build();

        var response = service.retrieve(new RetrievalRequest(
                "explain resource processing", Set.of(SERVICE_ID), 10, 256));

        assertThat(response.contextCharacters()).isEqualTo(256);
        assertThat(response.results()).singleElement().satisfies(result -> {
            assertThat(result.type()).isEqualTo(RetrievalResultType.HYBRID_MATCH);
            assertThat(result.content()).hasSize(256).endsWith("…");
            assertThat(result.evidence()).hasSize(1);
        });
    }

    @Test
    void passesTheExplicitResponseLanguageToTheContractInventory() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        var retrieval = new HybridRetrievalServiceTestBuilder(queries, mock(EmbeddingModelPort.class), properties(false)).build();
        retrieval.retrieve(new RetrievalRequest("Какие каналы и сообщения объявлены в AsyncAPI?",
                Set.of(SERVICE_ID), 5, 4096, "", "en-US"));
        var requested = ArgumentCaptor.forClass(StructuredFactIntent.class);
        verify(queries).findExactFacts(requested.capture(), any(), any(Integer.class));
        assertThat(requested.getValue().contractFormat()).isEqualTo("AsyncAPI");
        assertThat(requested.getValue().language()).isEqualTo("en");
    }

    @Test
    void unqualifiedMessageInventoryRetainsOrdinaryRetrievalForRepositoriesWithoutContractFacts() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        var chunk = candidate("chunk:1", RetrievalResultType.TEXT_MATCH, 1, "source excerpt");
        when(queries.searchText(any(), any(), any(Integer.class))).thenReturn(List.of(chunk));
        var retrieval = new HybridRetrievalServiceTestBuilder(queries, mock(EmbeddingModelPort.class), properties(false)).build();

        var answer = retrieval.retrieve(RetrievalRequest.defaults("Какие события получает приложение?", Set.of(SERVICE_ID)));
        assertThat(answer.directStructuredAnswer()).isFalse();
        assertThat(answer.results()).extracting(result -> result.content()).containsExactly("source excerpt");
        var explicit = retrieval.retrieve(RetrievalRequest.defaults("What messages are declared in the AsyncAPI contract?", Set.of(SERVICE_ID)));
        assertThat(explicit.directStructuredAnswer()).isTrue();
        assertThat(explicit.results()).isEmpty();
    }

    @Test
    void anOutgoingOnlyContractCannotAnswerAnIncomingQuestionFromUnrelatedSearchHits() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        var outgoing = candidate("node:send", RetrievalResultType.STRUCTURED_FACT, 1, "Declared SEND");
        when(queries.findExactFacts(any(), any(), any(Integer.class))).thenAnswer(call -> {
            StructuredFactIntent intent = call.getArgument(0);
            return intent.identifier().equals("ANY") ? List.of(outgoing) : List.of();
        });
        var retrieval = new HybridRetrievalServiceTestBuilder(queries, mock(EmbeddingModelPort.class), properties(false)).build();
        var response = retrieval.retrieve(RetrievalRequest.defaults("Which messages does the service receive?", Set.of(SERVICE_ID)));
        assertThat(response.directStructuredAnswer()).isTrue();
        assertThat(response.results()).isEmpty();
        verify(queries, never()).searchText(any(), any(), any(Integer.class));
    }

    @Test
    void skipsAnOversizeCompositeFactWithoutTruncatingItsFieldsOrLosingTheNextFact() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        var source = candidate("unused", RetrievalResultType.STRUCTURED_FACT, 1, "").evidence();
        var large = new RetrievalCandidate("node:a", SERVICE_ID, RetrievalResultType.STRUCTURED_FACT, 1,
                "source contract", "a".repeat(257), source, null, true);
        var next = new RetrievalCandidate("node:b", SERVICE_ID, RetrievalResultType.STRUCTURED_FACT, 1,
                "source contract", "Send Changed on resource.channel", source, null, true);
        when(queries.findExactFacts(any(), any(), any(Integer.class))).thenReturn(List.of(large, next));
        var retrieval = new HybridRetrievalServiceTestBuilder(queries, mock(EmbeddingModelPort.class), properties(false)).build();
        var answer = retrieval.retrieve(new RetrievalRequest("Which messages does the service send?", Set.of(SERVICE_ID), 10, 256));
        assertThat(answer.results()).singleElement().satisfies(result -> {
            assertThat(result.content()).isEqualTo("Send Changed on resource.channel");
            assertThat(result.evidence()).containsExactlyElementsOf(source);
        });
    }

    @Test
    void keepsLegacyKafkaFactsAvailableWithoutProjectionReadiness() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        EmbeddingModelPort model = mock(EmbeddingModelPort.class);
        ProjectionFactQueryPort projectionFacts = mock(ProjectionFactQueryPort.class);
        ArchitecturePathQueryPort paths = mock(ArchitecturePathQueryPort.class);
        when(queries.findExactFacts(any(), any(), any(Integer.class))).thenReturn(List.of(candidate(
                "relation:legacy", RetrievalResultType.STRUCTURED_FACT, 1, "consumer")));
        HybridRetrievalService service = new HybridRetrievalServiceTestBuilder(
                        queries, model, properties(false))
                .withProjectionFacts(projectionFacts)
                .withPaths(paths)
                .build();

        var response = service.retrieve(RetrievalRequest.defaults(
                "Which service consumes `asset.events`?", Set.of(SERVICE_ID)));

        assertThat(response.directStructuredAnswer()).isTrue();
        assertThat(response.projectionAvailability()).isNull();
        assertThat(response.pathAvailability()).isNull();
        assertThat(response.results()).hasSize(1);
        verify(projectionFacts, never()).findHttpFacts(any(), any(), any(Integer.class));
        verify(paths, never()).findPaths(any());
    }

    @Test
    void reportsWhyAnHttpDirectFactCannotBeReadInsteadOfReturningAFactualEmptyList() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        EmbeddingModelPort model = mock(EmbeddingModelPort.class);
        ProjectionFactQueryPort projectionFacts = mock(ProjectionFactQueryPort.class);
        ArchitecturePathQueryPort paths = mock(ArchitecturePathQueryPort.class);
        when(projectionFacts.findHttpFacts(any(), any(), any(Integer.class)))
                .thenReturn(new ProjectionReadResult<>(ProjectionAvailability.PENDING, List.of()));
        HybridRetrievalService service = new HybridRetrievalServiceTestBuilder(
                        queries, model, properties(false))
                .withProjectionFacts(projectionFacts)
                .withPaths(paths)
                .build();

        var response = service.retrieve(RetrievalRequest.defaults(
                "Which service calls endpoint `/v1/assets`?", Set.of(SERVICE_ID)));

        assertThat(response.directStructuredAnswer()).isTrue();
        assertThat(response.results()).isEmpty();
        assertThat(response.projectionAvailability()).isEqualTo(ProjectionAvailability.PENDING);
        assertThat(response.pathAvailability()).isNull();
        verify(queries, never()).findExactFacts(any(), any(), any(Integer.class));
        verify(paths, never()).findPaths(any());
    }

    @Test
    void passesTopRetrievedProvenanceToPathSeedDiscovery() {
        RetrievalQueryPort queries = mock(RetrievalQueryPort.class);
        EmbeddingModelPort model = mock(EmbeddingModelPort.class);
        ProjectionFactQueryPort projectionFacts = mock(ProjectionFactQueryPort.class);
        ArchitecturePathQueryPort paths = mock(ArchitecturePathQueryPort.class);
        RetrievalCandidate candidate = candidate(
                "node:seed", RetrievalResultType.STRUCTURED_FACT, 0.9, "asset event");
        when(queries.findRelations(any(), any(), any(Integer.class))).thenReturn(List.of());
        when(queries.findNodes(any(), any(), any(Integer.class))).thenReturn(List.of(candidate));
        when(queries.searchText(any(), any(), any(Integer.class))).thenReturn(List.of());
        when(paths.findPaths(any())).thenReturn(new PathRetrievalResponse(
                ProjectionAvailability.READY, PathAvailability.NO_CONFIRMED_PATH, List.of()));
        HybridRetrievalService service = new HybridRetrievalServiceTestBuilder(
                        queries, model, properties(false))
                .withProjectionFacts(projectionFacts)
                .withPaths(paths)
                .build();

        var response = service.retrieve(RetrievalRequest.defaults(
                "What happens after `asset.events`?", Set.of(SERVICE_ID, UUID.randomUUID())));

        assertThat(response.pathAvailability()).isEqualTo(PathAvailability.NO_CONFIRMED_PATH);
        ArgumentCaptor<PathRetrievalRequest> request =
                ArgumentCaptor.forClass(PathRetrievalRequest.class);
        verify(paths).findPaths(request.capture());
        assertThat(request.getValue().exactIdentifier()).isEqualTo("asset.events");
        assertThat(request.getValue().seedEvidenceIds()).containsExactly(EVIDENCE_ID);
    }

    private static RetrievalCandidate candidate(
            String key, RetrievalResultType type, double score, String content) {
        return new RetrievalCandidate(
                key,
                SERVICE_ID,
                type,
                score,
                "title",
                content,
                List.of(new RetrievalEvidence(
                        EVIDENCE_ID,
                        REPOSITORY_ID,
                        "orders",
                        SourceProvider.GITLAB,
                        "https://gitlab.example.com/team/orders.git",
                        "src/Orders.java",
                        1,
                        3,
                        "a".repeat(40),
                        "test-analyzer",
                        1)));
    }

    private static EmbeddingProperties properties(boolean enabled) {
        return new EmbeddingProperties(
                enabled,
                "openai-compatible",
                URI.create("http://localhost:11434/v1"),
                "nomic-embed-text:v1.5",
                "1.5.0",
                768,
                "COSINE",
                "",
                "COMPANY_NETWORK_ONLY",
                16,
                5,
                Duration.ofSeconds(1),
                Duration.ofSeconds(30),
                Duration.ofMinutes(2),
                Duration.ofSeconds(3),
                Duration.ofSeconds(30));
    }
}
