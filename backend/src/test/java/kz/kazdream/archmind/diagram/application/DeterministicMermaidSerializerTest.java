package kz.kazdream.archmind.diagram.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.diagram.domain.DiagramLink;
import kz.kazdream.archmind.diagram.domain.DiagramNode;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import org.junit.jupiter.api.Test;

class DeterministicMermaidSerializerTest {

    private static final UUID SERVICE_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID PEER_SERVICE_ID =
            UUID.fromString("10000000-0000-0000-0000-000000000002");
    private static final UUID FIRST_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID SECOND_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");

    private final DeterministicMermaidSerializer serializer = new DeterministicMermaidSerializer();

    @Test
    void serializesCyclesAndDuplicateLabelsDeterministically() {
        DiagramNode first = node(FIRST_ID, "orders");
        DiagramNode second = node(SECOND_ID, "orders");
        DiagramLink forward = link("30000000-0000-0000-0000-000000000002", first, second,
                RelationType.PRODUCES_EVENT);
        DiagramLink backward = link("30000000-0000-0000-0000-000000000001", second, first,
                RelationType.CONSUMES_EVENT);

        String one = serializer.serialize(List.of(second, first), List.of(forward, backward));
        String two = serializer.serialize(List.of(first, second), List.of(backward, forward));

        assertThat(one).isEqualTo(two);
        assertThat(one).startsWith("flowchart LR\n");
        assertThat(one).contains("n_20000000000000000000000000000001[\"orders\"]");
        assertThat(one).contains("%% link-id: link:30000000-0000-0000-0000-000000000001");
        assertThat(one).contains("CONSUMES EVENT", "PRODUCES EVENT");
    }

    @Test
    void carriesTheStableLinkIdIntoTheRenderedEdgeIdentifier() {
        DiagramNode first = node(FIRST_ID, "orders");
        DiagramNode second = node(SECOND_ID, "billing");

        String output = serializer.serialize(
                List.of(first, second),
                List.of(link("30000000-0000-0000-0000-000000000001", first, second,
                        RelationType.CALLS_HTTP)));

        assertThat(output).contains(
                "n_20000000000000000000000000000001 "
                        + "l_30000000000000000000000000000001@-->|\"CALLS HTTP\"| "
                        + "n_20000000000000000000000000000002");
    }

    /** Two facts about the same pair are one connection, and stay traceable to both relations. */
    @Test
    void drawsParallelRelationsBetweenTwoNodesAsASingleArrow() {
        DiagramNode service = node(FIRST_ID, "orders");
        DiagramNode table = node(SECOND_ID, "public.orders");
        DiagramLink merged = new DiagramLink(
                "link:30000000-0000-0000-0000-000000000001",
                service.id(),
                table.id(),
                List.of(
                        "relation:30000000-0000-0000-0000-000000000001",
                        "relation:30000000-0000-0000-0000-000000000002"),
                List.of(RelationType.READS_TABLE.name(), RelationType.WRITES_TABLE.name()));

        String output = serializer.serialize(List.of(service, table), List.of(merged));

        assertThat(output).contains("|\"READS TABLE, WRITES TABLE\"|");
        assertThat(output).contains(
                "%% link-id: link:30000000-0000-0000-0000-000000000001 relations: "
                        + "relation:30000000-0000-0000-0000-000000000001, "
                        + "relation:30000000-0000-0000-0000-000000000002");
        assertThat(output.lines().filter(line -> line.contains("-->"))).hasSize(1);
    }

    @Test
    void drawsEachDeclaredArchitectureKindWithItsOwnShapeAndStyleClass() {
        String output = serializer.serialize(
                List.of(
                        typed("20000000-0000-0000-0000-000000000001", "SERVICE", "orders"),
                        typed("20000000-0000-0000-0000-000000000002", "API_ENDPOINT", "GET /resources"),
                        typed("20000000-0000-0000-0000-000000000003", "EVENT_CHANNEL", "resource.changed"),
                        typed("20000000-0000-0000-0000-000000000004", "DATA_RESOURCE", "public.resources")),
                List.of());

        assertThat(output).contains(
                "n_20000000000000000000000000000001[[\"orders\"]]:::archmindService",
                "n_20000000000000000000000000000002([\"GET /resources\"]):::archmindEndpoint",
                "n_20000000000000000000000000000003{{\"resource.changed\"}}:::archmindChannel",
                "n_20000000000000000000000000000004[(\"public.resources\")]:::archmindDatastore");
    }

    /**
     * A resource only one service takes part in belongs inside that service's box. One that
     * several services take part in belongs to none of them and has to stay outside, where it
     * reads as the crossing point it is.
     */
    @Test
    void boxesWhatOneServiceOwnsAndLeavesASharedResourceOutside() {
        DiagramNode service = owned(SERVICE_ID, SERVICE_ID, "SERVICE", "source-service");
        DiagramNode peer = owned(PEER_SERVICE_ID, PEER_SERVICE_ID, "SERVICE", "consumer-service");
        DiagramNode ownEndpoint = shared(
                "20000000-0000-0000-0000-000000000003", "API_ENDPOINT", "GET /api/resources",
                Set.of(SERVICE_ID));
        DiagramNode sharedChannel = shared(
                "20000000-0000-0000-0000-000000000004", "EVENT_CHANNEL", "resource.changed",
                Set.of(SERVICE_ID, PEER_SERVICE_ID));

        String output = serializer.serialize(
                List.of(service, peer, ownEndpoint, sharedChannel), List.of());

        assertThat(output).contains("""
                    subgraph sg_10000000000000000000000000000001["source-service"]
                        n_10000000000000000000000000000001[["source-service"]]:::archmindService
                        n_20000000000000000000000000000003(["GET /api/resources"]):::archmindEndpoint
                    end
                """);
        assertThat(output)
                .contains("    n_20000000000000000000000000000004{{\"resource.changed\"}}");
        // The peer service is alone in the diagram, so a box around it would enclose only itself.
        assertThat(output).doesNotContain("sg_10000000000000000000000000000002");
    }

    /** A box needs the service itself in the diagram to take its name from. */
    @Test
    void leavesNodesUnboxedWhenTheOwningServiceIsNotItselfDrawn() {
        String output = serializer.serialize(
                List.of(
                        shared("20000000-0000-0000-0000-000000000003", "API_ENDPOINT", "GET /a",
                                Set.of(SERVICE_ID)),
                        shared("20000000-0000-0000-0000-000000000004", "DATA_RESOURCE", "public.a",
                                Set.of(SERVICE_ID))),
                List.of());

        assertThat(output).doesNotContain("subgraph");
        assertThat(output.lines()).hasSize(3);
    }

    @Test
    void escapesAnInteractionTypeThatDidNotComeFromTheRelationEnum() {
        DiagramNode first = node(FIRST_ID, "orders");
        DiagramNode second = node(SECOND_ID, "billing");
        DiagramLink injected = new DiagramLink(
                "link:30000000-0000-0000-0000-000000000001",
                first.id(),
                second.id(),
                List.of("relation:30000000-0000-0000-0000-000000000001"),
                List.of("CALLS\"| n_x --> n_y %% "));

        String output = serializer.serialize(List.of(first, second), List.of(injected));

        assertThat(output).doesNotContain("n_x", "n_y");
        assertThat(output.lines()).hasSize(5);
    }

    @Test
    void escapesSpecialCharactersAndMermaidInjectionFromLabels() {
        DiagramNode malicious = node(FIRST_ID,
                "source \" ] --> attacker[click me] <script>alert(1)</script>\nnext | ` #");

        String output = serializer.serialize(List.of(malicious), List.of());

        assertThat(output).doesNotContain("attacker[", "<script>", "\nnext", "`", " | ");
        assertThat(output).contains("&#34;", "&#93;", "&#91;", "&#60;", "&#62;", "&#124;", "&#96;", "&#35;");
        assertThat(output.lines()).hasSize(2);
    }

    /** A box title comes from repository data too, so it is escaped like any other label. */
    @Test
    void escapesTheServiceNameABoxIsTitledWith() {
        DiagramNode service = owned(SERVICE_ID, SERVICE_ID, "SERVICE", "source \"] --> attacker[x]");
        DiagramNode endpoint = shared(
                "20000000-0000-0000-0000-000000000003", "API_ENDPOINT", "GET /a", Set.of(SERVICE_ID));

        String output = serializer.serialize(List.of(service, endpoint), List.of());

        assertThat(output).contains("subgraph sg_10000000000000000000000000000001[\"source &#34;");
        assertThat(output).doesNotContain("attacker[");
    }

    @Test
    void rendersAnUnknownFutureResourceKindWithTheGenericNodeShape() {
        DiagramNode futureResource = new DiagramNode(
                "node:" + FIRST_ID,
                null,
                "OBJECT_STORAGE_BUCKET",
                "archive-bucket",
                Map.of("region", "arbitrary"),
                Set.of(SERVICE_ID),
                List.of(UUID.randomUUID()));

        String output = serializer.serialize(List.of(futureResource), List.of());

        assertThat(output)
                .contains("n_20000000000000000000000000000001[\"archive-bucket\"]:::archmindGeneric");
        assertThat(futureResource.type()).isEqualTo("OBJECT_STORAGE_BUCKET");
        assertThat(futureResource.serviceId()).isNull();
    }

    private static DiagramNode owned(UUID id, UUID serviceId, String kind, String label) {
        return new DiagramNode(
                "node:" + id, serviceId, kind, label, Map.of(), Set.of(serviceId),
                List.of(UUID.randomUUID()));
    }

    private static DiagramNode shared(
            String id, String kind, String label, Set<UUID> participatingServiceIds) {
        return new DiagramNode(
                "node:" + id, null, kind, label, Map.of(), participatingServiceIds,
                List.of(UUID.randomUUID()));
    }

    private static DiagramNode typed(String id, String kind, String label) {
        return shared(id, kind, label, Set.of(SERVICE_ID));
    }

    private static DiagramNode node(UUID id, String label) {
        return new DiagramNode(
                "node:" + id,
                SERVICE_ID,
                NodeType.CODE_SYMBOL,
                label,
                Map.of(),
                List.of(UUID.randomUUID()));
    }

    private static DiagramLink link(
            String id, DiagramNode source, DiagramNode target, RelationType... types) {
        return new DiagramLink(
                "link:" + id,
                source.id(),
                target.id(),
                List.of("relation:" + id),
                Arrays.stream(types).map(Enum::name).toList());
    }
}
