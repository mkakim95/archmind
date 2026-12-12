package kz.kazdream.archmind.environment.application.port.out;

import java.util.List;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Edge;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

public interface EnvironmentAnalyzer {
    record Result(List<Edge> edges, List<String> diagnostics) {}
    String version();
    boolean selects(Binding binding, String path);
    Result resolve(Binding binding, List<IndexingFileInput> files, List<AnalysisContribution> deployment);
}
