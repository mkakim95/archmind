package kz.kazdream.archmind.knowledge.application.port.out;

import java.util.Objects;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.Evidence;

/** Canonical node and evidence persisted as one attribute observation. */
public record SavedNodeObservation(ArchitectureNode node, Evidence evidence) {

    public SavedNodeObservation {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(evidence, "evidence");
    }
}
