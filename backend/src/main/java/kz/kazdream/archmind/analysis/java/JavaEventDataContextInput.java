package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.CompilationUnit;
import java.util.Map;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;

record JavaEventDataContextInput(
        CompilationUnit unit,
        JavaStringConstantScopes stringConstants,
        Map<String, String> configurationPrefixes,
        Map<String, DatabaseTableMapping> entityTables) {
}
