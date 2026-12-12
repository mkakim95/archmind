package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.body.MethodDeclaration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

/** Only sanitized, explicitly named HTTP factories participate in cross-file lookups. */
final class HttpBeanCollector implements RepositoryContextCollector {
    static final String NAMESPACE = "spring-http-bean";
    private static final String BEAN = "org.springframework.context.annotation.Bean";
    private final List<AnalysisContribution> declarations = new ArrayList<>();

    @Override
    public boolean supportsIncremental() {
        return true;
    }

    @Override
    public boolean accepts(String path) {
        return path.toLowerCase(Locale.ROOT).endsWith(".java");
    }

    @Override
    public void add(IndexingFileInput file) {
        if (!file.content().contains("Bean")) return;
        var parsed = new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE)).parse(file.content());
        if (!parsed.isSuccessful()) throw new IllegalArgumentException("Cannot parse Java HTTP factories");
        var unit = parsed.getResult().orElseThrow();
        var scope = new HttpReceiverScope(unit);
        for (var method : unit.findAll(MethodDeclaration.class)) {
            var bean = method.getAnnotations().stream().filter(a -> scope.matches(a.getNameAsString(), BEAN))
                    .findFirst();
            if (bean.isEmpty()) continue;
            var type = List.of(HttpBindingResolver.WEB_CLIENT, HttpBindingResolver.REST_CLIENT,
                    HttpBindingResolver.REST_TEMPLATE).stream().filter(t -> scope.matches(method.getTypeAsString(), t))
                    .findFirst();
            if (type.isEmpty()) continue;
            String name = scope.annotation(method, BEAN);
            if (name == null && bean.get().isMarkerAnnotationExpr()) name = method.getNameAsString();
            if (name == null || !name.matches("[a-zA-Z0-9._-]+")) continue;
            var origin = new AnalysisInput.Origin(file.repositoryId(), file.commitSha(), file.path(),
                    JavaAstExtractionContext.lineOf(method, true), JavaAstExtractionContext.lineOf(method, false),
                    JavaRestFileAnalyzer.ANALYZER_NAME, JavaRestFileAnalyzer.VERSION);
            var base = method.getBody().filter(body -> body.getStatements().size() == 1)
                    .map(body -> body.getStatement(0)).filter(stmt -> stmt.isReturnStmt())
                    .flatMap(stmt -> stmt.asReturnStmt().getExpression())
                    .flatMap(e -> scope.source(e, type.get())).map(HttpReceiverScope.Source::base)
                    .map(HttpBindingResolver::safeBase).orElse(null);
            declarations.add(new AnalysisContribution(NAMESPACE, type.get() + ":" + name, base, origin));
        }
    }

    @Override
    public RepositoryAnalysisContext build() {
        return RepositoryAnalysisContext.declarations(declarations);
    }

    @Override
    public RepositoryAnalysisContext resolve(RepositoryAnalysisContext context) {
        var bindings = new LinkedHashMap<>(context.bindings());
        ContextDeclarations.grouped(context, NAMESPACE).forEach((key, candidates) -> {
            var input = ContextDeclarations.input(NAMESPACE, key, candidates, List.of());
            if (candidates.size() > 1) {
                input = new AnalysisInput(NAMESPACE, key, AnalysisInput.State.AMBIGUOUS, input.digest(), input.origins());
            }
            bindings.put(input.id(), input);
        });
        return new RepositoryAnalysisContext(context.configurationProperties(), context.configurationPropertyPrefixes(),
                context.entityTables(), context.snapshotNodesByFile(), context.contributionsByPath(), bindings);
    }
}
