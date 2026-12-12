package kz.kazdream.archmind.environment.application.port.out;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Journey;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Edge;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

public interface EnvironmentAnalyzer {
    record Fact(UUID service, String kind, Map<String, Object> attributes, List<Origin> origins) {}
    record Result(List<Edge> edges, List<String> diagnostics, List<Fact> facts) {
        public Result(List<Edge> edges, List<String> diagnostics) { this(edges, diagnostics, List.of()); }
    }
    default List<Journey> link(List<Fact> facts, Map<UUID, String> names) { return List.of(); }
    default boolean selectsSource(Binding binding, String path) { return false; }
    String version();
    boolean selects(Binding binding, String path);
    Result resolve(Binding binding, List<IndexingFileInput> files, List<AnalysisContribution> deployment);
}
