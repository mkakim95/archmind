package kz.kazdream.archmind.diagram;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "archmind.diagram")
public record DiagramProperties(
        double minimumEvidenceConfidence,
        int maxNodes,
        int maxEdges) {

    public DiagramProperties {
        if (minimumEvidenceConfidence < 0 || minimumEvidenceConfidence > 1) {
            throw new IllegalArgumentException(
                    "archmind.diagram.minimum-evidence-confidence must be between 0 and 1");
        }
        if (maxNodes < 2 || maxNodes > 500) {
            throw new IllegalArgumentException("archmind.diagram.max-nodes must be between 2 and 500");
        }
        if (maxEdges < 1 || maxEdges > 1_000) {
            throw new IllegalArgumentException("archmind.diagram.max-edges must be between 1 and 1000");
        }
    }
}
