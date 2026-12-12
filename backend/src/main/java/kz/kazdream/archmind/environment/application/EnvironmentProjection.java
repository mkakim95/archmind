package kz.kazdream.archmind.environment.application;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.environment.domain.InputRevision;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;

public record EnvironmentProjection(String environment, String revision, List<InputRevision> inputs,
                                    List<Edge> edges, List<Gap> coverage, List<Journey> journeys) {
    public record Journey(boolean confirmed, String reason, List<Step> steps, String endpoint) {
        public Journey(boolean confirmed, String reason, List<Step> steps) {
            this(confirmed, reason, steps, null);
        }
        public Journey {
            steps = List.copyOf(steps);
            if (steps.isEmpty()) throw new IllegalArgumentException("Missing source");
        }
    }
    public record Step(UUID serviceId, String serviceName, String method, String path, List<Origin> evidence) {
        public Step {
            evidence = evidence.stream().distinct().toList();
            if (evidence.isEmpty()) throw new IllegalArgumentException("Missing evidence");
        }
    }
    public record Gap(UUID serviceId, String reason) {}
    public record Edge(UUID serviceId, String property, String destination, List<Origin> origins) {
        public Edge {
            origins = origins.stream().distinct().toList();
            if (origins.isEmpty()) throw new IllegalArgumentException("A declaration needs evidence");
        }
    }
}
