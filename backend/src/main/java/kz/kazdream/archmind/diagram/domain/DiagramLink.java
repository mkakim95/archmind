package kz.kazdream.archmind.diagram.domain;

import java.util.List;

/**
 * One arrow on the drawing. Several verified relations between the same two nodes share a single
 * arrow — a service that both reads and writes a table is one connection carrying two facts, not
 * two connections — so a link names the edges it draws and nothing is lost by merging them.
 */
public record DiagramLink(
        String id,
        String sourceNodeId,
        String targetNodeId,
        List<String> edgeIds,
        List<String> relationTypes) {

    public DiagramLink {
        edgeIds = List.copyOf(edgeIds);
        relationTypes = List.copyOf(relationTypes);
    }
}
