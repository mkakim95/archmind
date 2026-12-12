package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.TypeDeclaration;
import java.util.List;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

record JavaEventDataContextInput(
        CompilationUnit unit,
        JavaStringConstantScopes stringConstants,
        IndexingFileInput file,
        List<AnalysisContribution> declarations) {

    void declare(TypeDeclaration<?> declaration, String namespace, String value) {
        var range = declaration.getRange().orElseThrow();
        var origin = new Origin(file.repositoryId(), file.commitSha(), file.path(), range.begin.line, range.end.line,
                JavaEventDataFileAnalyzer.ANALYZER_NAME, JavaEventDataFileAnalyzer.VERSION);
        String simple = declaration.getNameAsString();
        String qualified = JavaEventDataAstSupport.qualifiedTypeName(unit, declaration);
        declarations.add(new AnalysisContribution(namespace, simple, value, origin));
        if (!qualified.equals(simple)) {
            declarations.add(new AnalysisContribution(namespace, qualified, value, origin));
        }
    }
}
