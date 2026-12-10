package kz.kazdream.archmind.diagram.domain;

import java.util.List;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;

public record VerifiedDiagram(
        DiagramType type,
        String mermaid,
        List<DiagramNode> nodes,
        List<DiagramEdge> edges,
        /** The arrows actually drawn, each carrying one or more of the edges above. */
        List<DiagramLink> links,
        List<DiagramEvidence> evidence,
        boolean truncated,
        ProjectionAvailability projectionAvailability) {

    public VerifiedDiagram {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
        links = List.copyOf(links);
        evidence = List.copyOf(evidence);
    }

    public VerifiedDiagram(
            DiagramType type,
            String mermaid,
            List<DiagramNode> nodes,
            List<DiagramEdge> edges,
            List<DiagramLink> links,
            List<DiagramEvidence> evidence,
            boolean truncated) {
        this(type, mermaid, nodes, edges, links, evidence, truncated, null);
    }
}
