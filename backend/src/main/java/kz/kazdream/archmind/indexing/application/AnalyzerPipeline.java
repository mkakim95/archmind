package kz.kazdream.archmind.indexing.application;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.ContentDigest;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class AnalyzerPipeline {

    private static final String NO_FACTS_HASH = "non-architecture-sha256:";
    private final List<FileAnalyzer> analyzers;
    private final Set<String> nonArchitectureVersions;

    static final AnalyzerPipeline METADATA_ONLY = new AnalyzerPipeline();

    private AnalyzerPipeline() {
        analyzers = List.of();
        nonArchitectureVersions = Set.of();
    }

    @Autowired
    public AnalyzerPipeline(List<FileAnalyzer> analyzers) {
        this.analyzers = analyzers.stream()
                .sorted(Comparator.comparing(FileAnalyzer::name))
                .toList();
        this.nonArchitectureVersions = analyzers.stream()
                .filter(analyzer -> !analyzer.contributesArchitectureFacts())
                .map(analyzer -> analyzer.name() + "@" + analyzer.version())
                .collect(Collectors.toUnmodifiableSet());
        if (this.analyzers.isEmpty()) {
            throw new IllegalStateException("at least one file analyzer is required");
        }
    }

    public String parserVersion(IndexingFileInput file) {
        return parserVersion(selected(file, null));
    }

    public String parserVersion(IndexingFileInput file, RepositoryAnalysisContext context) {
        var selected = selected(file, context);
        var inputs = AnalysisInput.sorted(selected.stream()
                .flatMap(analyzer -> analyzer.inputs(file, context).stream()).toList());
        if (inputs.isEmpty()) {
            return parserVersion(selected);
        }
        StringBuilder signature = versions(selected);
        inputs.forEach(input -> AnalysisInput.append(signature, input.signature()));
        return compactVersion(signature.toString(), selected.stream().noneMatch(FileAnalyzer::contributesArchitectureFacts));
    }

    /** Changing the collector contract or installing a capability invalidates stored declaration coverage. */
    public String contextSignature() {
        return sha256(versions(analyzers).toString());
    }

    private static StringBuilder versions(List<FileAnalyzer> selected) {
        StringBuilder signature = new StringBuilder("analysis-inputs-v1");
        selected.forEach(analyzer -> AnalysisInput.append(signature, analyzer.name(), analyzer.version()));
        return signature;
    }

    public RepositoryAnalysisContext mergeContext(RepositoryAnalysisContext surviving, RepositoryAnalysisContext changes) {
        return contextCollector().resolve(surviving.merge(changes));
    }

    private String parserVersion(List<FileAnalyzer> selected) {
        if (selected.isEmpty()) {
            return "unsupported";
        }
        String signature = selected.stream()
                .map(analyzer -> analyzer.name() + "@" + analyzer.version())
                .reduce((left, right) -> left + "," + right)
                .orElseThrow();
        return signature.length() <= 120 ? signature
                : compactVersion(signature, selected.stream().noneMatch(FileAnalyzer::contributesArchitectureFacts));
    }

    /** Recognizes persisted provenance only when every analyzer is explicitly known to produce no facts. */
    public boolean knownWithoutArchitectureFacts(String parserVersion) {
        if (parserVersion == null) {
            return false;
        }
        String analysis = parserVersion.split(";technology=", 2)[0];
        if (analysis.startsWith(NO_FACTS_HASH)) {
            return analysis.substring(NO_FACTS_HASH.length()).matches("[0-9a-f]{64}");
        }
        return analysis.equals("unsupported")
                || Arrays.stream(analysis.split(",", -1)).allMatch(nonArchitectureVersions::contains);
    }

    static String compactVersion(String version, boolean noArchitectureFacts) {
        return (noArchitectureFacts ? NO_FACTS_HASH : "pipeline-sha256:") + sha256(version);
    }

    public FileAnalysisResult analyze(IndexingFileInput file) {
        RepositoryContextCollector collector = contextCollector();
        if (!collector.acceptsCompanion(file.path())) {
            return analyze(file, RepositoryAnalysisContext.empty());
        }
        collector.addCompanion(file);
        return analyze(file, collector.build());
    }

    public FileAnalysisResult analyze(
            IndexingFileInput file,
            RepositoryAnalysisContext context) {
        if (this == METADATA_ONLY) return FileAnalysisResult.empty();
        var selected = selected(file, context);
        var result = FileAnalysisResult.merge(selected.stream()
                .map(analyzer -> analyzer.analyze(file, context))
                .toList());
        var inputs = new ArrayList<>(result.inputs());
        selected.stream().filter(analyzer -> !(analyzer instanceof FileAnalyzer.EvidenceBased))
                .forEach(analyzer -> inputs.addAll(analyzer.inputs(file, context)));
        var contributions = new ArrayList<>(result.contributions());
        contributions.addAll(context.contributions(file.path()));
        return new FileAnalysisResult(result.nodes(), result.relations(), result.chunks(), inputs, contributions);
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

    private List<FileAnalyzer> selected(IndexingFileInput file, RepositoryAnalysisContext context) {
        if (file.isBinary()) {
            return List.of();
        }
        return analyzers.stream()
                .filter(analyzer -> context == null ? analyzer.supports(file) : analyzer.supports(file, context))
                .toList();
    }

    /**
     * Fans one file out to the analyzers that want it. Ordering of the merged result follows the
     * analyzer order, so a streamed pass and an in-memory pass produce the same context.
     */
    private record CompositeContextCollector(List<RepositoryContextCollector> collectors)
            implements RepositoryContextCollector {

        @Override
        public boolean supportsIncremental() {
            return collectors.stream().allMatch(RepositoryContextCollector::supportsIncremental);
        }

        @Override
        public boolean accepts(String path) {
            return collectors.stream().anyMatch(collector -> collector.accepts(path));
        }

        @Override
        public boolean acceptsCompanion(String path) {
            return collectors.stream().anyMatch(collector -> collector.acceptsCompanion(path));
        }

        @Override
        public boolean hasSnapshotRoots() {
            return collectors.stream().anyMatch(RepositoryContextCollector::hasSnapshotRoots);
        }

        @Override
        public void addCompanion(IndexingFileInput file) {
            if (!file.isBinary()) {
                collectors.forEach(collector -> collector.addCompanion(file));
            }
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
            return resolve(context);
        }

        @Override
        public RepositoryAnalysisContext resolve(RepositoryAnalysisContext declarations) {
            var context = declarations;
            for (RepositoryContextCollector collector : collectors) {
                context = collector.resolve(context);
            }
            return context;
        }
    }

    public static String sha256(String value) {
        return ContentDigest.sha256(value);
    }
}
