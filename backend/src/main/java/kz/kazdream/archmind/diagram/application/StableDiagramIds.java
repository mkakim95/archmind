package kz.kazdream.archmind.diagram.application;

import java.util.UUID;

final class StableDiagramIds {

    private StableDiagramIds() {}

    static String node(UUID id) {
        return "node:" + id;
    }

    static String edge(UUID id) {
        return "relation:" + id;
    }

    /** The drawn arrow a group of parallel edges shares, named after the first of them. */
    static String link(String stableEdgeId) {
        return "link:" + stableEdgeId.substring("relation:".length());
    }

    /**
     * Mermaid identifiers for the stable ids above. Dashes are dropped so the rendered
     * identifier never contains one, which lets a reader of the SVG split Mermaid's own
     * {@code flowchart-<id>-<index>} node identifiers back apart without ambiguity.
     */
    static String mermaidNode(String stableNodeId) {
        return "n_" + stableNodeId.substring("node:".length()).replace("-", "");
    }

    static String mermaidLink(String stableLinkId) {
        return "l_" + stableLinkId.substring("link:".length()).replace("-", "");
    }

    static String mermaidServiceBox(UUID serviceId) {
        return "sg_" + serviceId.toString().replace("-", "");
    }
}
