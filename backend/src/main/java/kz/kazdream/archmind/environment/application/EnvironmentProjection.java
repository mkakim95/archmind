package kz.kazdream.archmind.environment.application;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.environment.domain.InputRevision;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;

public record EnvironmentProjection(String environment, String revision, List<InputRevision> inputs,
                                    List<Edge> edges, List<Gap> coverage) {
    public record Gap(UUID serviceId, String reason) {}
    public record Edge(UUID serviceId, String property, String destination, List<Origin> origins) {
        public Edge {
            origins = origins.stream().distinct().toList();
            if (origins.isEmpty()) throw new IllegalArgumentException("A declaration needs evidence");
        }
    }
}
