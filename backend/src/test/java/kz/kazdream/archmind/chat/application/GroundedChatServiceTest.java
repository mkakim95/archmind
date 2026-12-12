package kz.kazdream.archmind.chat.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.chat.ChatProperties;
import kz.kazdream.archmind.chat.application.port.out.ChatHistoryStore.StartedTurn;
import kz.kazdream.archmind.chat.application.port.out.ChatHistoryStore;
import kz.kazdream.archmind.chat.application.port.out.GroundedChatModelPort;
import kz.kazdream.archmind.chat.domain.ChatAnswerStatus;
import kz.kazdream.archmind.chat.domain.ChatResponseMode;
import kz.kazdream.archmind.diagram.application.DiagramCommand;
import kz.kazdream.archmind.diagram.application.port.in.VerifiedDiagramUseCase;
import kz.kazdream.archmind.diagram.domain.DiagramType;
import kz.kazdream.archmind.diagram.domain.VerifiedDiagram;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.retrieval.application.port.in.HybridRetrievalUseCase;
import kz.kazdream.archmind.retrieval.domain.ArchitecturePathStep;
import kz.kazdream.archmind.retrieval.domain.GraphVertex;
import kz.kazdream.archmind.retrieval.domain.HybridRetrievalResponse;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.RetrievalResult;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import kz.kazdream.archmind.retrieval.domain.RetrievedPath;
import kz.kazdream.archmind.retrieval.domain.RetrievedRelation;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.source.application.SourceLinkService;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.gitlab.GitLabSourceLinkBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class GroundedChatServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-22T06:00:00Z");
    private static final UUID ORDERS = UUID.randomUUID();
    private static final UUID REPORTING = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final UUID ASSISTANT_ID = UUID.randomUUID();

    private HybridRetrievalUseCase retrieval;
    private CatalogLookup catalog;
    private ChatHistoryStore history;
    private GroundedChatModelPort model;
    private VerifiedDiagramUseCase diagrams;
    private GroundedChatService chat;

    @BeforeEach
    void setUp() {
        retrieval = mock(HybridRetrievalUseCase.class);
        catalog = mock(CatalogLookup.class);
        history = mock(ChatHistoryStore.class);
        model = mock(GroundedChatModelPort.class);
        diagrams = mock(VerifiedDiagramUseCase.class);
        when(catalog.findService(ORDERS)).thenReturn(Optional.of(service(ORDERS, "orders", true)));
        when(catalog.findService(REPORTING)).thenReturn(Optional.of(service(REPORTING, "reporting", true)));
        when(history.start(nullable(UUID.class), any(), any(), any()))
                .thenReturn(new StartedTurn(SESSION_ID, UUID.randomUUID(), List.of()));
        when(history.appendAssistant(any(), any(), any(), any(), nullable(kz.kazdream.archmind.linking.domain.ProjectionAvailability.class), nullable(kz.kazdream.archmind.linking.domain.PathAvailability.class), any(), any(), any()))
                .thenReturn(ASSISTANT_ID);
        when(diagrams.generate(any())).thenReturn(Optional.empty());
        chat = new GroundedChatServiceTestBuilder(
                        retrieval,
                        catalog,
                        history,
                        model,
                        new SourceLinkService(List.of(new GitLabSourceLinkBuilder())),
                        properties(0.6))
                .withDiagrams(diagrams)
                .withClock(Clock.fixed(NOW, ZoneOffset.UTC))
                .build();
    }

    @Test
    void answersExactFactsDirectlyWithoutCallingTheModel() {
        RetrievalResult relation = relationResult(ORDERS, 0.95);
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "Who consumes resource.changed?", true, 100, List.of(relation)));

        var answer = chat.ask(new ChatCommand(
                null, "Who consumes `resource.changed`?", Set.of(ORDERS)));

        assertThat(answer.mode()).isEqualTo(ChatResponseMode.DIRECT);
        assertThat(answer.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(answer.diagnostics()).isNull();
        assertThat(answer.answer()).isEqualTo("orders consumes resource.changed via OrdersConsumer.");
        assertThat(answer.evidence()).singleElement().satisfies(source -> {
            assertThat(source.analyzer()).isEqualTo("java-events");
            assertThat(source.url()).isEqualTo(
                    "https://gitlab.example.com/team/orders/-/blob/"
                            + "a".repeat(40) + "/src/OrdersConsumer.java#L10-14");
        });
        verify(model, never()).answer(any());
    }

    @Test
    void rejectsACompositeStatementWithOnlyPartOfItsEvidenceAboveThreshold() {
        var result = new RetrievalResult("node:1", ORDERS, RetrievalResultType.STRUCTURED_FACT, 1,
                "Contract", "Declared message", List.of(evidence(ORDERS, 1, "a"), evidence(ORDERS, 0.4, "a")), null, true);
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse("inventory", true, 16, List.of(result)));
        var answer = chat.ask(new ChatCommand(null, "Which messages does the service send?", Set.of(ORDERS)));
        assertThat(answer.status()).isEqualTo(ChatAnswerStatus.INSUFFICIENT_DATA);
        assertThat(answer.passages()).isEmpty();
        assertThat(answer.evidence()).isEmpty();
        verify(model, never()).answer(any());
    }

    @Test
    void usesThePreviousSubjectForSearchAndRequiresFreshCitationsOnFollowUp() {
        var prior = new ConversationTurn("Which event is published?", "The event is resource.changed.");
        when(history.start(eq(SESSION_ID), any(), any(), any()))
                .thenReturn(new StartedTurn(SESSION_ID, UUID.randomUUID(), List.of(prior)));
        var result = chunkResult(ORDERS, "resource.changed contains resourceId", "a");
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "fields", false, 100, List.of(result)));
        String currentId = result.evidence().getFirst().evidenceId().toString();
        when(model.answer(any())).thenReturn(new GroundedModelResponse(List.of(
                new GroundedClaim("The field is `resourceId`.", List.of(currentId), null),
                new GroundedClaim("Old unverified claim", List.of(UUID.randomUUID().toString()), null))));

        var answer = chat.ask(new ChatCommand(SESSION_ID, "What fields does it have?", Set.of(ORDERS)));
        var query = ArgumentCaptor.forClass(RetrievalRequest.class);
        verify(retrieval).retrieve(query.capture());
        assertThat(query.getValue().query()).isEqualTo("What fields does it have?");
        assertThat(query.getValue().searchQuery()).contains("resource.changed");
        var prompt = ArgumentCaptor.forClass(GroundedModelRequest.class);
        verify(model).answer(prompt.capture());
        assertThat(prompt.getValue().conversation()).containsExactly(prior);
        assertThat(answer.passages()).singleElement().satisfies(passage -> {
            assertThat(passage.text()).isEqualTo("The field is `resourceId`.");
            assertThat(passage.evidenceIds()).containsExactly(UUID.fromString(currentId));
        });
    }

    @Test
    void aLaterProjectionCannotSupplyADiagramForEarlierCitations() {
        var revision = new java.util.concurrent.atomic.AtomicLong(1);
        var service = new GroundedChatServiceTestBuilder(retrieval, catalog, history, model,
                new SourceLinkService(List.of(new GitLabSourceLinkBuilder())), properties(0.6))
                .withDiagrams(diagrams)
                .withPublications(ids -> List.of(Long.toString(revision.get())))
                .build();
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "Who consumes resource.changed?", true, 100, List.of(relationResult(ORDERS, 0.95))));
        when(diagrams.generate(any())).thenAnswer(call -> {
            revision.incrementAndGet();
            return Optional.of(new VerifiedDiagram(DiagramType.KAFKA, "flowchart LR\n",
                    List.of(), List.of(), List.of(), List.of(), false));
        });

        var answer = service.ask(new ChatCommand(null, "Who consumes resource.changed?", Set.of(ORDERS)));
        assertThat(answer.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(answer.evidence()).hasSize(1);
        assertThat(answer.diagram()).isNull();
    }

    @Test
    void attachesOnlyTheVerifiedDiagramSelectedByGroundedRelationIds() {
        RetrievalResult relation = relationResult(ORDERS, 0.95);
        VerifiedDiagram verified = new VerifiedDiagram(
                DiagramType.KAFKA, "flowchart LR\n", List.of(), List.of(), List.of(), List.of(),
                false);
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "Who consumes resource.changed?", true, 100, List.of(relation)));
        when(diagrams.generate(any())).thenReturn(Optional.of(verified));

        var answer = chat.ask(new ChatCommand(
                null, "Who consumes resource.changed?", Set.of(ORDERS)));

        assertThat(answer.diagram()).isSameAs(verified);
        ArgumentCaptor<DiagramCommand> selection = ArgumentCaptor.forClass(DiagramCommand.class);
        verify(diagrams).generate(selection.capture());
        assertThat(selection.getValue().serviceIds()).containsExactly(ORDERS);
        assertThat(selection.getValue().selectedEdgeIds()).containsExactly(relation.relation().id());
        assertThat(selection.getValue().selectedNodeIds()).isEmpty();
    }

    @Test
    void validatesAMultiServiceExplanationAndKeepsSelectionInScope() {
        RetrievalResult orders = chunkResult(ORDERS, "Orders publishes resource.changed", "a");
        RetrievalResult reporting = chunkResult(REPORTING, "Reporting consumes resource.changed", "b");
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "flow", false, 200, List.of(orders, reporting)));
        when(model.answer(any())).thenAnswer(invocation -> {
            GroundedModelRequest request = invocation.getArgument(0);
            return new GroundedModelResponse(List.of(new GroundedClaim(
                    "Orders publishes resource.changed and Reporting consumes it",
                    request.context().stream().flatMap(item -> item.evidenceIds().stream()).toList(),
                    null)));
        });

        var answer = chat.ask(new ChatCommand(
                null, "Explain the resource flow", Set.of(ORDERS, REPORTING), "en"));

        assertThat(answer.mode()).isEqualTo(ChatResponseMode.LLM);
        assertThat(answer.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(answer.evidence()).hasSize(2);
        ArgumentCaptor<RetrievalRequest> request = ArgumentCaptor.forClass(RetrievalRequest.class);
        verify(retrieval).retrieve(request.capture());
        assertThat(request.getValue().serviceIds()).containsExactlyInAnyOrder(ORDERS, REPORTING);
        ArgumentCaptor<GroundedModelRequest> modelRequest =
                ArgumentCaptor.forClass(GroundedModelRequest.class);
        verify(model).answer(modelRequest.capture());
        assertThat(modelRequest.getValue().responseLocale()).isEqualTo("en");
        assertThat(modelRequest.getValue().context())
                .extracting(GroundingItem::serviceId)
                .containsExactlyInAnyOrder(ORDERS, REPORTING);
    }

    @Test
    void acceptsACompleteOrderedPathAndUsesItsExactStepIdsForTheDiagram() {
        RetrievedPath path = path();
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "flow",
                false,
                0,
                List.of(),
                List.of(path),
                ProjectionAvailability.READY,
                PathAvailability.READY));
        when(model.answer(any())).thenReturn(new GroundedModelResponse(path.steps().stream()
                .map(step -> new GroundedClaim(
                        step.source().label() + " then " + step.target().label(),
                        List.of(step.evidence().getFirst().evidenceId().toString()),
                        new GroundedRelationClaim(
                                step.id(),
                                step.interaction(),
                                step.source().label(),
                                step.target().label()),
                        path.id()))
                .toList()));

        var answer = chat.ask(new ChatCommand(
                null, "Explain the service flow", Set.of(ORDERS, REPORTING), "en"));

        assertThat(answer.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(answer.pathAvailability()).isEqualTo(PathAvailability.READY);
        assertThat(answer.evidence()).hasSize(2);
        ArgumentCaptor<DiagramCommand> selection = ArgumentCaptor.forClass(DiagramCommand.class);
        verify(diagrams).generate(selection.capture());
        assertThat(selection.getValue().selectedEdgeIds())
                .containsExactlyInAnyOrderElementsOf(
                        path.steps().stream().map(ArchitecturePathStep::id).toList());
    }

    @Test
    void rejectsPathClaimsWhoseStepsAreReturnedInAnotherOrder() {
        RetrievedPath path = path();
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "flow",
                false,
                0,
                List.of(),
                List.of(path),
                ProjectionAvailability.READY,
                PathAvailability.READY));
        List<ArchitecturePathStep> reversed = new java.util.ArrayList<>(path.steps());
        java.util.Collections.reverse(reversed);
        when(model.answer(any())).thenReturn(new GroundedModelResponse(reversed.stream()
                .map(step -> new GroundedClaim(
                        "reordered step",
                        List.of(step.evidence().getFirst().evidenceId().toString()),
                        new GroundedRelationClaim(
                                step.id(),
                                step.interaction(),
                                step.source().label(),
                                step.target().label()),
                        path.id()))
                .toList()));

        var answer = chat.ask(new ChatCommand(
                null, "Explain the service flow", Set.of(ORDERS, REPORTING), "en"));

        assertThat(answer.status()).isEqualTo(ChatAnswerStatus.INSUFFICIENT_DATA);
        assertThat(answer.answer()).isEqualTo(GroundedChatService.INSUFFICIENT_DATA);
        verify(diagrams, never()).generate(any());
    }

    @Test
    void explainsAPathWhoseStepFailsTheConfidenceCheck() {
        var path = path();
        var step = path.steps().getFirst();
        var weak = new ArchitecturePathStep(step.interactionId(), step.id(), step.source(),
                step.interaction(), step.target(), step.confidence(), List.of(evidence(ORDERS, 0.5, "a")));
        var partial = new RetrievedPath(path.id(), List.of(weak, path.steps().getLast()), path.score());
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse("flow", false, 0,
                List.of(), List.of(partial), ProjectionAvailability.READY, PathAvailability.READY));

        var answer = chat.ask(new ChatCommand(null, "Explain the flow", Set.of(ORDERS, REPORTING)));
        assertThat(answer.diagnostics().reason().name()).isEqualTo("PATH_UNVERIFIED");
        assertThat(answer.diagnostics().observations()).singleElement().satisfies(item ->
                assertThat(item.source().id()).isEqualTo(weak.evidence().getFirst().evidenceId()));
        assertThat(answer.evidence()).isEmpty();
        verify(model, never()).answer(any());
    }

    @Test
    void doesNotInvokeTheModelWhileTheSelectedProjectionIsPending() {
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "flow",
                false,
                0,
                List.of(),
                List.of(),
                ProjectionAvailability.PENDING,
                PathAvailability.PENDING));

        var answer = chat.ask(new ChatCommand(
                null, "Explain the service flow", Set.of(ORDERS, REPORTING), "en"));

        assertThat(answer.status()).isEqualTo(ChatAnswerStatus.INSUFFICIENT_DATA);
        assertThat(answer.projectionAvailability()).isEqualTo(ProjectionAvailability.PENDING);
        assertThat(answer.pathAvailability()).isEqualTo(PathAvailability.PENDING);
        assertThat(answer.diagnostics().reason().name()).isEqualTo("PATH_UNVERIFIED");
        verify(model, never()).answer(any());
    }

    @Test
    void refusesExactlyWhenNoEvidenceOrOnlyLowConfidenceEvidenceExists() {
        when(retrieval.retrieve(any()))
                .thenReturn(new HybridRetrievalResponse("unknown", false, 0, List.of()))
                .thenReturn(new HybridRetrievalResponse(
                        "weak", false, 50, List.of(relationResult(ORDERS, 0.4))));

        var noEvidence = chat.ask(new ChatCommand(null, "Unknown architecture?", Set.of(ORDERS)));
        var lowConfidence = chat.ask(new ChatCommand(null, "Weak architecture?", Set.of(ORDERS)));

        assertThat(noEvidence.answer()).isEqualTo(GroundedChatService.INSUFFICIENT_DATA);
        assertThat(lowConfidence.answer()).isEqualTo(GroundedChatService.INSUFFICIENT_DATA);
        assertThat(noEvidence.status()).isEqualTo(ChatAnswerStatus.INSUFFICIENT_DATA);
        assertThat(lowConfidence.evidence()).isEmpty();
        assertThat(noEvidence.diagnostics().reason().name()).isEqualTo("NO_MATCHING_EVIDENCE");
        assertThat(lowConfidence.diagnostics().reason().name()).isEqualTo("LOW_CONFIDENCE");
        assertThat(lowConfidence.passages()).isEmpty();
        assertThat(lowConfidence.diagnostics().observations()).singleElement().satisfies(item -> {
            assertThat(item.source().confidence()).isEqualTo(0.4);
            assertThat(item.source().commitSha()).isEqualTo("a".repeat(40));
        });
        verify(model, never()).answer(any());
    }

    @Test
    void discardsAnyRetrievedResultOutsideTheSelectedServices() {
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "scope", false, 50, List.of(chunkResult(REPORTING, "Reporting fact", "b"))));

        var answer = chat.ask(new ChatCommand(null, "Orders only", Set.of(ORDERS)));

        assertThat(answer.answer()).isEqualTo(GroundedChatService.INSUFFICIENT_DATA);
        assertThat(answer.evidence()).isEmpty();
        assertThat(answer.diagnostics().observations()).isEmpty();
        verify(model, never()).answer(any());
    }

    @Test
    void dropsMismatchedOrUnknownModelClaimsAndRefuses() {
        RetrievalResult stored = relationResult(ORDERS, 0.95);
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "relation", false, 100, List.of(stored)));
        when(model.answer(any())).thenReturn(new GroundedModelResponse(List.of(
                new GroundedClaim("Invented", List.of(UUID.randomUUID().toString()), null),
                new GroundedClaim(
                        "Wrong type",
                        List.of(stored.evidence().getFirst().evidenceId().toString()),
                        new GroundedRelationClaim(
                                stored.relation().id(),
                                "PRODUCES_EVENT",
                                stored.relation().source(),
                                stored.relation().target())))));

        var answer = chat.ask(new ChatCommand(null, "Explain relation", Set.of(ORDERS)));

        assertThat(answer.answer()).isEqualTo(GroundedChatService.INSUFFICIENT_DATA);
        assertThat(answer.evidence()).isEmpty();
        assertThat(answer.diagnostics().reason().name()).isEqualTo("ANSWER_UNVERIFIED");
    }

    @Test
    void surfacesProviderFailureWithoutPersistingAFabricatedAssistantAnswer() {
        when(retrieval.retrieve(any())).thenReturn(new HybridRetrievalResponse(
                "explain", false, 100, List.of(chunkResult(ORDERS, "context", "c"))));
        when(model.answer(any())).thenThrow(new ChatProviderException("timeout"));

        assertThatThrownBy(() -> chat.ask(new ChatCommand(null, "Explain it", Set.of(ORDERS))))
                .isInstanceOf(ChatProviderException.class);

        verify(history, never()).appendAssistant(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsUnknownAndInactiveSelectionsBeforePersistenceOrRetrieval() {
        UUID unknown = UUID.randomUUID();
        when(catalog.findService(unknown)).thenReturn(Optional.empty());
        when(catalog.findService(ORDERS)).thenReturn(Optional.of(service(ORDERS, "orders", false)));

        assertThatThrownBy(() -> chat.ask(new ChatCommand(null, "Question", Set.of(unknown))))
                .isInstanceOfSatisfying(ChatRequestException.class,
                        exception -> assertThat(exception.code()).isEqualTo("UNKNOWN_SERVICE"));
        assertThatThrownBy(() -> chat.ask(new ChatCommand(null, "Question", Set.of(ORDERS))))
                .isInstanceOfSatisfying(ChatRequestException.class,
                        exception -> assertThat(exception.code()).isEqualTo("INACTIVE_SERVICE"));

        verify(history, never()).start(any(), any(), any(), any());
        verify(retrieval, never()).retrieve(any());
    }

    private static RetrievalResult relationResult(UUID serviceId, double confidence) {
        RetrievedRelation relation = new RetrievedRelation(
                "relation:" + UUID.randomUUID(),
                "CONSUMES_EVENT",
                "OrdersConsumer",
                "resource.changed");
        return new RetrievalResult(
                relation.id(),
                serviceId,
                RetrievalResultType.STRUCTURED_FACT,
                1,
                "orders · CONSUMES_EVENT",
                "orders consumes resource.changed via OrdersConsumer",
                List.of(evidence(serviceId, confidence, "a")),
                relation);
    }

    private static RetrievedPath path() {
        UUID resourceId = UUID.randomUUID();
        GraphVertex orders = new GraphVertex(
                "node:" + ORDERS,
                GraphVertex.Kind.SERVICE,
                ORDERS,
                null,
                "orders",
                Set.of(ORDERS),
                true);
        GraphVertex resource = new GraphVertex(
                "node:" + resourceId,
                GraphVertex.Kind.RESOURCE,
                null,
                "EVENT_CHANNEL",
                "asset.events",
                Set.of(ORDERS, REPORTING),
                false);
        GraphVertex reporting = new GraphVertex(
                "node:" + REPORTING,
                GraphVertex.Kind.SERVICE,
                REPORTING,
                null,
                "reporting",
                Set.of(REPORTING),
                true);
        UUID producesId = UUID.randomUUID();
        UUID consumesId = UUID.randomUUID();
        ArchitecturePathStep produces = new ArchitecturePathStep(
                producesId,
                "relation:" + producesId,
                orders,
                "PRODUCES_EVENT",
                resource,
                0.95,
                List.of(evidence(ORDERS, 0.95, "a")));
        ArchitecturePathStep consumes = new ArchitecturePathStep(
                consumesId,
                "relation:" + consumesId,
                resource,
                "CONSUMES_EVENT",
                reporting,
                0.95,
                List.of(evidence(REPORTING, 0.95, "b")));
        return new RetrievedPath(
                "path:" + UUID.randomUUID(), List.of(produces, consumes), 0.855);
    }

    private static RetrievalResult chunkResult(UUID serviceId, String content, String shaCharacter) {
        return new RetrievalResult(
                "chunk:" + UUID.randomUUID(),
                serviceId,
                RetrievalResultType.HYBRID_MATCH,
                0.85,
                "source",
                content,
                List.of(evidence(serviceId, 0.9, shaCharacter)),
                null);
    }

    private static RetrievalEvidence evidence(UUID serviceId, double confidence, String shaCharacter) {
        String repository = serviceId.equals(ORDERS) ? "orders" : "reporting";
        return new RetrievalEvidence(
                UUID.randomUUID(),
                UUID.randomUUID(),
                repository,
                SourceProvider.GITLAB,
                "https://gitlab.example.com/team/" + repository + ".git",
                "src/OrdersConsumer.java",
                10,
                14,
                shaCharacter.repeat(40),
                "java-events",
                confidence);
    }

    private static CatalogServiceReference service(UUID id, String name, boolean active) {
        return new CatalogServiceReference(
                id,
                name,
                SourceProvider.GITLAB,
                "https://gitlab.example.com/team/" + name + ".git",
                100,
                "main",
                active);
    }

    private static ChatProperties properties(double minimumConfidence) {
        return new ChatProperties(20, 24_000, minimumConfidence);
    }
}
