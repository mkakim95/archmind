package kz.kazdream.archmind.environment.application.port.out;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

public interface DeploymentAnalyzer {
    /** Values only live in the service-local resolver. Repeated equal contributions carry joint origins. */
    record Result(@JsonIgnore List<AnalysisContribution> declarations, List<String> diagnostics) {
        public Result {
            declarations = List.copyOf(declarations);
            diagnostics = List.copyOf(diagnostics);
        }
        public static Result incomplete(String reason) {
            return new Result(List.of(), List.of(reason));
        }
        @Override public String toString() {
            return "Result[count=" + declarations.size() + ", diagnostics=" + diagnostics + "]";
        }
    }

    String capability();
    String version();
    boolean selects(Binding binding, String path);
    Result read(Binding binding, List<IndexingFileInput> files);
}
