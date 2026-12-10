package kz.kazdream.archmind.diagram.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import kz.kazdream.archmind.diagram.domain.DiagramLink;
import kz.kazdream.archmind.diagram.domain.DiagramNode;
import org.springframework.stereotype.Component;

@Component
public class DeterministicMermaidSerializer {

    private static final String SERVICE_KIND = "SERVICE";

    public String serialize(List<DiagramNode> nodes, List<DiagramLink> links) {
        List<DiagramNode> ordered = nodes.stream()
                .sorted(Comparator.comparing(DiagramNode::id))
                .toList();
        Map<UUID, List<DiagramNode>> boxes = serviceBoxes(ordered);
        Set<String> boxed = boxes.values().stream()
                .flatMap(List::stream)
                .map(DiagramNode::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        StringBuilder mermaid = new StringBuilder("flowchart LR\n");
        ordered.stream()
                .filter(node -> !boxed.contains(node.id()))
                .forEach(node -> declare(mermaid, node, "    "));
        boxes.forEach((serviceId, group) -> {
            mermaid.append("    subgraph ")
                    .append(StableDiagramIds.mermaidServiceBox(serviceId))
                    .append("[\"")
                    .append(escapeLabel(serviceName(group)))
                    .append("\"]\n");
            group.forEach(node -> declare(mermaid, node, "        "));
            mermaid.append("    end\n");
        });
        links.stream()
                .sorted(Comparator.comparing(DiagramLink::id))
                .forEach(link -> draw(mermaid, link));
        return mermaid.toString();
    }

    private static void declare(StringBuilder mermaid, DiagramNode node, String indent) {
        NodeShape shape = NodeShape.of(node.type());
        mermaid.append(indent)
                .append(StableDiagramIds.mermaidNode(node.id()))
                .append(shape.open())
                .append(escapeLabel(node.label()))
                .append(shape.close())
                .append(":::")
                .append(shape.styleClass())
                .append('\n');
    }

    private static void draw(StringBuilder mermaid, DiagramLink link) {
        mermaid.append("    %% link-id: ")
                .append(link.id())
                .append(" relations: ")
                .append(String.join(", ", link.edgeIds()))
                .append('\n')
                .append("    ")
                .append(StableDiagramIds.mermaidNode(link.sourceNodeId()))
                .append(' ')
                .append(StableDiagramIds.mermaidLink(link.id()))
                .append("@-->|\"")
                .append(escapeLabel(String.join(", ", link.relationTypes()).replace('_', ' ')))
                .append("\"| ")
                .append(StableDiagramIds.mermaidNode(link.targetNodeId()))
                .append('\n');
    }

    /**
     * The services worth drawing a box around, in service order. A box is only earned when the
     * diagram holds the service itself — that node supplies the title, and a box nobody can name
     * says less than no box — and when it would enclose more than that node alone.
     *
     * <p>A resource several services take part in is deliberately left outside every box: it
     * belongs to none of them exclusively, and standing between the boxes is what makes it read
     * as the crossing point it is.
     */
    private static Map<UUID, List<DiagramNode>> serviceBoxes(List<DiagramNode> ordered) {
        Map<UUID, List<DiagramNode>> boxes = new TreeMap<>();
        for (DiagramNode node : ordered) {
            UUID owner = owningService(node);
            if (owner != null) {
                boxes.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(node);
            }
        }
        boxes.values().removeIf(group -> group.size() < 2 || serviceName(group) == null);
        return boxes;
    }

    private static UUID owningService(DiagramNode node) {
        if (node.serviceId() != null) {
            return node.serviceId();
        }
        return node.participatingServiceIds().size() == 1
                ? node.participatingServiceIds().iterator().next()
                : null;
    }

    private static String serviceName(List<DiagramNode> group) {
        return group.stream()
                .filter(node -> SERVICE_KIND.equalsIgnoreCase(node.type()))
                .map(DiagramNode::label)
                .findFirst()
                .orElse(null);
    }

    /**
     * How a node is drawn. The serializer decides the outline and the class name only; the
     * colours live in the interface stylesheet, so one rendered diagram follows whichever
     * theme the reader has active instead of carrying baked-in palette values.
     */
    private enum NodeShape {
        SERVICE("archmindService", "[[\"", "\"]]"),
        ENDPOINT("archmindEndpoint", "([\"", "\"])"),
        CHANNEL("archmindChannel", "{{\"", "\"}}"),
        DATASTORE("archmindDatastore", "[(\"", "\")]"),
        GENERIC("archmindGeneric", "[\"", "\"]");

        /**
         * Architecture kinds an analyzer or link resolver may declare, mapped to an outline.
         * The table is open on purpose: a kind no adapter declares yet — or one a future
         * adapter adds — falls back to the generic outline rather than being dropped, guessed
         * at, or given a shape that would overstate what is known about it.
         */
        private static final Map<String, NodeShape> BY_KIND = Map.of(
                SERVICE_KIND, SERVICE,
                "API_ENDPOINT", ENDPOINT,
                "EVENT_CHANNEL", CHANNEL,
                "KAFKA_TOPIC", CHANNEL,
                "KAFKA_EVENT", CHANNEL,
                "DATA_RESOURCE", DATASTORE,
                "DATABASE", DATASTORE,
                "DATABASE_TABLE", DATASTORE);

        private final String styleClass;
        private final String open;
        private final String close;

        NodeShape(String styleClass, String open, String close) {
            this.styleClass = styleClass;
            this.open = open;
            this.close = close;
        }

        static NodeShape of(String kind) {
            if (kind == null) {
                return GENERIC;
            }
            return BY_KIND.getOrDefault(kind.strip().toUpperCase(Locale.ROOT), GENERIC);
        }

        String styleClass() {
            return styleClass;
        }

        String open() {
            return open;
        }

        String close() {
            return close;
        }
    }

    static String escapeLabel(String raw) {
        if (raw == null) {
            return "";
        }
        String normalized = raw.codePoints()
                .map(codePoint -> Character.isWhitespace(codePoint) ? ' ' : codePoint)
                .filter(codePoint -> !Character.isISOControl(codePoint)
                        && Character.getType(codePoint) != Character.FORMAT)
                .limit(200)
                .mapToObj(DeterministicMermaidSerializer::safeCodePoint)
                .collect(Collectors.joining())
                .replaceAll(" +", " ")
                .strip();
        return normalized;
    }

    private static String safeCodePoint(int codePoint) {
        if (Character.isLetterOrDigit(codePoint)
                || codePoint == ' '
                || ".,:/_()@+-".indexOf(codePoint) >= 0) {
            return new String(Character.toChars(codePoint));
        }
        return "&#" + codePoint + ";";
    }
}
