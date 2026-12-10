package kz.kazdream.archmind.indexing.application;

import java.util.Comparator;
import java.util.List;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.analysis.ContentDigest;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import org.springframework.stereotype.Service;

@Service
public class AnalyzerPipeline {

    private final List<FileAnalyzer> analyzers;

    public AnalyzerPipeline(List<FileAnalyzer> analyzers) {
        this.analyzers = analyzers.stream()
                .sorted(Comparator.comparing(FileAnalyzer::name))
                .toList();
        if (this.analyzers.isEmpty()) {
            throw new IllegalStateException("at least one file analyzer is required");
        }
    }

    public String parserVersion(IndexingFileInput file) {
        List<FileAnalyzer> selected = selected(file);
        if (selected.isEmpty()) {
            return "unsupported";
        }
        String signature = selected.stream()
                .map(analyzer -> analyzer.name() + "@" + analyzer.version())
                .reduce((left, right) -> left + "," + right)
                .orElseThrow();
        return signature.length() <= 120 ? signature : "pipeline-sha256:" + sha256(signature);
    }

    public FileAnalysisResult analyze(IndexingFileInput file) {
        return analyze(file, RepositoryAnalysisContext.empty());
    }

    public FileAnalysisResult analyze(
            IndexingFileInput file,
            RepositoryAnalysisContext context) {
        return FileAnalysisResult.merge(selected(file).stream()
                .map(analyzer -> analyzer.analyze(file, context))
                .toList());
    }

    /**
     * Opens one collector over every analyzer. A full index streams the repository through it so
     * that only the collected facts, not the files, stay on the heap.
     */
    public RepositoryContextCollector contextCollector() {
        return new CompositeContextCollector(analyzers.stream()
                .map(FileAnalyzer::contextCollector)
                .toList());
    }

    /** Collects context from a file list that is already in memory, in path order. */
    public RepositoryAnalysisContext prepareContext(List<IndexingFileInput> files) {
        RepositoryContextCollector collector = contextCollector();
        files.stream()
                .sorted(Comparator.comparing(IndexingFileInput::path))
                .filter(file -> collector.accepts(file.path()))
                .forEach(collector::add);
        return collector.build();
    }

    private List<FileAnalyzer> selected(IndexingFileInput file) {
        if (file.isBinary()) {
            return List.of();
        }
        return analyzers.stream().filter(analyzer -> analyzer.supports(file)).toList();
    }

    /**
     * Fans one file out to the analyzers that want it. Ordering of the merged result follows the
     * analyzer order, so a streamed pass and an in-memory pass produce the same context.
     */
    private record CompositeContextCollector(List<RepositoryContextCollector> collectors)
            implements RepositoryContextCollector {

        @Override
        public boolean accepts(String path) {
            return collectors.stream().anyMatch(collector -> collector.accepts(path));
        }

        @Override
        public void add(IndexingFileInput file) {
            if (file.isBinary()) {
                return;
            }
            for (RepositoryContextCollector collector : collectors) {
                if (collector.accepts(file.path())) {
                    collector.add(file);
                }
            }
        }

        @Override
        public RepositoryAnalysisContext build() {
            RepositoryAnalysisContext context = RepositoryAnalysisContext.empty();
            for (RepositoryContextCollector collector : collectors) {
                context = context.merge(collector.build());
            }
            return context;
        }
    }

    public static String sha256(String value) {
        return ContentDigest.sha256(value);
    }
}
