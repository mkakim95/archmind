package kz.kazdream.archmind.diagram.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.diagram.DiagramProperties;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramEvidence;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramNode;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramRelation;
import kz.kazdream.archmind.diagram.application.port.out.ProjectionDiagramQueryPort;
import kz.kazdream.archmind.diagram.domain.DiagramType;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionReadResult;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class VerifiedDiagramServiceTest {

    private static final UUID ORDERS = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID BILLING = UUID.fromString("10000000-0000-0000-0000-000000000002");
    private static final UUID OUTSIDE = UUID.fromString("10000000-0000-0000-0000-000000000003");

    private DiagramQueryPort queries;
    private ProjectionDiagramQueryPort projectionQueries;
    private CatalogLookup catalog;
    private VerifiedDiagramService service;

    @BeforeEach
    void setUp() {
        queries = mock(DiagramQueryPort.class);
        projectionQueries = mock(ProjectionDiagramQueryPort.class);
        catalog = mock(CatalogLookup.class);
        SourceLinkPort sourceLinks = mock(SourceLinkPort.class);
        when(catalog.findService(ORDERS)).thenReturn(Optional.of(catalogService(ORDERS, "orders", true)));
        when(catalog.findService(BILLING)).thenReturn(Optional.of(catalogService(BILLING, "billing", true)));
        when(sourceLinks.create(any(), any(), any(), any(), any(), any())).thenReturn("https://gitlab/source");
        when(projectionQueries.findVerifiedInteractions(any(), any(), anyDouble()))
                .thenReturn(new ProjectionReadResult<>(ProjectionAvailability.READY, List.of()));
        service = new VerifiedDiagramService(
                queries,
                projectionQueries,
                catalog,
                sourceLinks,
                new DiagramProperties(0.6, 80, 120),
                new DeterministicMermaidSerializer());
    }

    @Test
    void buildsEveryProjectionTypeFromVerifiedInScopeRelationsWithEvidence() {
        List<StoredDiagramRelation> all = new ArrayList<>();
        int index = 1;
        for (RelationType type : RelationType.values()) {
            all.add(relation(index++, type, ORDERS, ORDERS, 0.95));
        }
        all.add(relation(index++, RelationType.CALLS_HTTP, ORDERS, OUTSIDE, 0.95));
        all.add(relation(index, RelationType.CALLS_HTTP, ORDERS, ORDERS, 0.4));
        when(queries.findVerifiedRelations(any(), any(), anyDouble())).thenReturn(all);

        var combined = service.generate(new DiagramCommand(
                "show architecture", Set.of(ORDERS), DiagramType.COMBINED, Set.of(), Set.of()));

        assertThat(combined).isPresent();
        assertThat(combined.orElseThrow().edges())
                .extracting(edge -> edge.type())
                .containsExactlyInAnyOrder(
                        "EXPOSES_API",
                        "PRODUCES_EVENT",
                        "CONSUMES_EVENT",
                        "READS_TABLE",
                        "WRITES_TABLE",
                        "REFERENCES_TABLE");
        assertThat(combined.orElseThrow().edges())
                .allSatisfy(edge -> assertThat(edge.evidenceIds()).isNotEmpty());
        assertThat(combined.orElseThrow().nodes())
                .allSatisfy(node -> {
                    assertThat(node.serviceId()).isEqualTo(ORDERS);
                    assertThat(node.evidenceIds()).isNotEmpty();
                });
        assertThat(combined.orElseThrow().evidence()).hasSize(RelationType.values().length - 1);
    }

    @Test
    void resolvesKafkaIntentAndQueriesOnlyKafkaRelations() {
        when(queries.findVerifiedRelations(any(), any(), anyDouble())).thenReturn(List.of());

        assertThat(service.generate(DiagramCommand.automatic(
                "Show the Kafka topic flow", Set.of(ORDERS)))).isEmpty();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Set<RelationType>> types = ArgumentCaptor.forClass(Set.class);
        verify(queries).findVerifiedRelations(any(), types.capture(), anyDouble());
        assertThat(types.getValue())
                .containsExactlyInAnyOrder(RelationType.PRODUCES_EVENT, RelationType.CONSUMES_EVENT);
    }

    @Test
    void preservesIndependentNodeEvidenceAndEveryDistinctEdgeSource() {
        StoredDiagramEvidence sourceEvidence = evidence(21, 0.91);
        StoredDiagramEvidence targetEvidence = evidence(22, 0.92);
        StoredDiagramEvidence firstEdgeEvidence = evidence(23, 0.93);
        StoredDiagramEvidence secondEdgeEvidence = evidence(24, 0.94);
        StoredDiagramNode source = new StoredDiagramNode(
                UUID.randomUUID(),
                ORDERS,
                NodeType.CODE_SYMBOL,
                "caller",
                Map.of("kind", "DATABASE_QUERY"),
                List.of(sourceEvidence));
        StoredDiagramNode target = new StoredDiagramNode(
                UUID.randomUUID(), ORDERS, NodeType.API_ENDPOINT, "GET /orders",
                Map.of("httpMethod", "GET", "path", "/orders"),
                List.of(targetEvidence));
        StoredDiagramRelation relation = new StoredDiagramRelation(
                UUID.randomUUID(), ORDERS, RelationType.CALLS_HTTP, source, target,
                List.of(secondEdgeEvidence, firstEdgeEvidence, secondEdgeEvidence));
        when(projectionQueries.findVerifiedInteractions(any(), any(), anyDouble()))
                .thenReturn(new ProjectionReadResult<>(
                        ProjectionAvailability.READY, List.of(relation)));

        var result = service.generate(new DiagramCommand(
                "REST", Set.of(ORDERS), DiagramType.REST, Set.of(), Set.of())).orElseThrow();

        assertThat(result.edges()).singleElement().satisfies(edge -> assertThat(edge.evidenceIds())
                .containsExactly(secondEdgeEvidence.id(), firstEdgeEvidence.id()));
        assertThat(result.nodes())
                .filteredOn(node -> node.id().equals("node:" + source.id()))
                .singleElement()
                .satisfies(node -> {
                    assertThat(node.attributes()).containsEntry("kind", "DATABASE_QUERY");
                    assertThat(node.evidenceIds()).containsExactly(sourceEvidence.id());
                });
        assertThat(result.evidence()).extracting(item -> item.id())
                .containsExactlyInAnyOrder(
                        sourceEvidence.id(), targetEvidence.id(),
                        firstEdgeEvidence.id(), secondEdgeEvidence.id());
    }

    @Test
    void rejectsUnknownOrInconsistentLlmSelections() {
        StoredDiagramRelation verified = relation(1, RelationType.CALLS_HTTP, ORDERS, ORDERS, 0.95);
        when(projectionQueries.findVerifiedInteractions(any(), any(), anyDouble()))
                .thenReturn(new ProjectionReadResult<>(
                        ProjectionAvailability.READY, List.of(verified)));
        String edgeId = "relation:" + verified.id();
        String sourceId = "node:" + verified.source().id();

        assertThatThrownBy(() -> service.generate(new DiagramCommand(
                        "REST diagram", Set.of(ORDERS), DiagramType.REST,
                        Set.of("node:" + UUID.randomUUID()), Set.of())))
                .isInstanceOfSatisfying(DiagramRequestException.class,
                        exception -> assertThat(exception.code()).isEqualTo("INVALID_DIAGRAM_SELECTION"));
        assertThatThrownBy(() -> service.generate(new DiagramCommand(
                        "REST diagram", Set.of(ORDERS), DiagramType.REST,
                        Set.of(sourceId), Set.of(edgeId))))
                .isInstanceOfSatisfying(DiagramRequestException.class,
                        exception -> assertThat(exception.code()).isEqualTo("INVALID_DIAGRAM_SELECTION"));
        assertThatThrownBy(() -> service.generate(new DiagramCommand(
                        "REST diagram", Set.of(ORDERS), DiagramType.REST,
                        Set.of(), Set.of("relation:'); click attacker"))))
                .isInstanceOf(DiagramRequestException.class);
    }

    @Test
    void capsGraphsDeterministicallyAndReportsTruncation() {
        service = new VerifiedDiagramService(
                queries,
                projectionQueries,
                catalog,
                mock(SourceLinkPort.class),
                new DiagramProperties(0.6, 4, 2),
                new DeterministicMermaidSerializer());
        List<StoredDiagramRelation> relations = List.of(
                relation(3, RelationType.READS_TABLE, ORDERS, ORDERS, 0.9),
                relation(1, RelationType.CONSUMES_EVENT, ORDERS, ORDERS, 0.9),
                relation(2, RelationType.PRODUCES_EVENT, ORDERS, ORDERS, 0.9));
        when(queries.findVerifiedRelations(any(), any(), anyDouble())).thenReturn(relations);

        var result = service.generate(new DiagramCommand(
                "all", Set.of(ORDERS), DiagramType.COMBINED, Set.of(), Set.of())).orElseThrow();

        assertThat(result.truncated()).isTrue();
        assertThat(result.edges()).hasSize(2);
        assertThat(result.nodes()).hasSize(4);
        assertThat(result.edges()).extracting(edge -> edge.type())
                .containsExactly("CONSUMES_EVENT", "PRODUCES_EVENT");
    }

    @Test
    void returnsProjectionAvailabilityInsteadOfClaimingAnEmptyRestGraph() {
        when(projectionQueries.findVerifiedInteractions(any(), any(), anyDouble()))
                .thenReturn(new ProjectionReadResult<>(
                        ProjectionAvailability.PENDING, List.of()));

        var result = service.generate(new DiagramCommand(
                "REST", Set.of(ORDERS), DiagramType.REST, Set.of(), Set.of())).orElseThrow();

        assertThat(result.projectionAvailability()).isEqualTo(ProjectionAvailability.PENDING);
        assertThat(result.edges()).isEmpty();
        verify(queries, org.mockito.Mockito.never())
                .findVerifiedRelations(any(), any(), anyDouble());
    }

    @Test
    void returnsNoDiagramWhenNoVerifiedRelationSurvives() {
        when(queries.findVerifiedRelations(any(), any(), anyDouble())).thenReturn(List.of(
                relation(1, RelationType.WRITES_TABLE, ORDERS, ORDERS, 0.2)));

        assertThat(service.generate(new DiagramCommand(
                "data", Set.of(ORDERS), DiagramType.DATA, Set.of(), Set.of()))).isEmpty();
    }

    /**
     * A service that both reads and writes one table is one connection carrying two facts. Both
     * relations stay in the payload and stay traceable through the link that draws them.
     */
    @Test
    void drawsParallelRelationsBetweenTheSamePairOfNodesAsOneLink() {
        UUID serviceNode = UUID.fromString("20000000-0000-0000-0000-000000000001");
        UUID tableNode = UUID.fromString("20000000-0000-0000-0000-000000000002");
        when(queries.findVerifiedRelations(any(), any(), anyDouble())).thenReturn(List.of(
                betweenSameNodes(1, RelationType.READS_TABLE, serviceNode, tableNode),
                betweenSameNodes(2, RelationType.WRITES_TABLE, serviceNode, tableNode)));

        var diagram = service.generate(new DiagramCommand(
                "data", Set.of(ORDERS), DiagramType.DATA, Set.of(), Set.of())).orElseThrow();

        assertThat(diagram.edges()).hasSize(2);
        assertThat(diagram.links()).hasSize(1);
        assertThat(diagram.links().getFirst().edgeIds()).containsExactly(
                "relation:30000000-0000-0000-0000-000000000001",
                "relation:30000000-0000-0000-0000-000000000002");
        assertThat(diagram.links().getFirst().relationTypes())
                .containsExactly("READS_TABLE", "WRITES_TABLE");
        assertThat(diagram.mermaid().lines().filter(line -> line.contains("-->"))).hasSize(1);
    }

    @Test
    void landscapeTraversesSharedResourcesInBothDirectionsAndKeepsOnlyVisibleEvidence() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(catalog.findService(OUTSIDE)).thenReturn(Optional.of(catalogService(OUTSIDE, "consumer", true)));
        var scope = Set.of(ORDERS, BILLING, OUTSIDE);
        when(projectionQueries.findVerifiedInteractions(any(), any(), anyDouble())).thenReturn(
                new ProjectionReadResult<>(ProjectionAvailability.READY, List.of(
                        interaction(1, ORDERS, first, true),
                        interaction(2, BILLING, first, false),
                        interaction(3, BILLING, second, true),
                        interaction(4, OUTSIDE, second, false),
                        interaction(5, OUTSIDE, UUID.randomUUID(), true))));

        var near = service.landscape(scope, DiagramType.COMBINED, ORDERS, 1).orElseThrow();
        assertThat(near.edges()).hasSize(2);
        assertThat(near.evidence()).extracting(item -> item.startLine()).containsExactly(1, 2);
        var wider = service.landscape(scope, DiagramType.COMBINED, ORDERS, 2).orElseThrow();
        assertThat(wider.evidence()).extracting(item -> item.startLine()).containsExactly(1, 2, 3, 4);
        assertThat(service.landscape(scope, DiagramType.COMBINED, null, 1).orElseThrow().edges()).hasSize(5);
        assertThat(service.landscape(scope, DiagramType.DATA, null, 1)).isEmpty();
    }

    private static StoredDiagramRelation interaction(int index, UUID owner, UUID resourceId, boolean outgoing) {
        var support = List.of(evidence(index, 0.9));
        var service = new StoredDiagramNode(owner, owner, "SERVICE", "service", Map.of(), support);
        var resource = new StoredDiagramNode(resourceId, null, "EVENT_CHANNEL", "channel", Map.of(), support);
        return new StoredDiagramRelation(UUID.randomUUID(), owner, outgoing ? "PRODUCES_EVENT" : "CONSUMES_EVENT",
                outgoing ? service : resource, outgoing ? resource : service, support);
    }

    private static StoredDiagramRelation betweenSameNodes(
            int index, RelationType type, UUID sourceNodeId, UUID targetNodeId) {
        StoredDiagramEvidence evidence = evidence(index, 0.95);
        return new StoredDiagramRelation(
                UUID.fromString("30000000-0000-0000-0000-%012d".formatted(index)),
                ORDERS,
                type,
                new StoredDiagramNode(
                        sourceNodeId, ORDERS, NodeType.SERVICE, "orders", Map.of(),
                        List.of(evidence)),
                new StoredDiagramNode(
                        targetNodeId, ORDERS, NodeType.DATABASE_TABLE, "public.orders", Map.of(),
                        List.of(evidence)),
                List.of(evidence));
    }

    private static StoredDiagramRelation relation(
            int index,
            RelationType type,
            UUID relationService,
            UUID targetService,
            double confidence) {
        UUID relationId = UUID.fromString("30000000-0000-0000-0000-%012d".formatted(index));
        StoredDiagramEvidence evidence = evidence(index, confidence);
        StoredDiagramNode source = new StoredDiagramNode(
                UUID.fromString("20000000-0000-0000-0000-%012d".formatted(index * 2 - 1)),
                relationService,
                NodeType.CODE_SYMBOL,
                "source-" + index,
                Map.of(),
                List.of(evidence));
        StoredDiagramNode target = new StoredDiagramNode(
                UUID.fromString("20000000-0000-0000-0000-%012d".formatted(index * 2)),
                targetService,
                targetType(type),
                "target-" + index,
                Map.of(),
                List.of(evidence));
        return new StoredDiagramRelation(
                relationId, relationService, type, source, target, List.of(evidence));
    }

    private static StoredDiagramEvidence evidence(int index, double confidence) {
        return new StoredDiagramEvidence(
                UUID.fromString("40000000-0000-0000-0000-%012d".formatted(index)),
                UUID.randomUUID(),
                "orders",
                SourceProvider.GITLAB,
                "https://gitlab.example.com/team/orders.git",
                "src/Architecture.java",
                index,
                index + 1,
                "a".repeat(40),
                "fixture",
                confidence);
    }

    private static NodeType targetType(RelationType type) {
        return switch (type) {
            case EXPOSES_API, CALLS_HTTP -> NodeType.API_ENDPOINT;
            case PRODUCES_EVENT, CONSUMES_EVENT -> NodeType.KAFKA_TOPIC;
            case READS_TABLE, WRITES_TABLE, REFERENCES_TABLE -> NodeType.DATABASE_TABLE;
        };
    }

    private static CatalogServiceReference catalogService(UUID id, String name, boolean active) {
        return new CatalogServiceReference(
                id,
                name,
                SourceProvider.GITLAB,
                "https://gitlab.example.com/team/" + name + ".git",
                1,
                "main",
                active);
    }
}
