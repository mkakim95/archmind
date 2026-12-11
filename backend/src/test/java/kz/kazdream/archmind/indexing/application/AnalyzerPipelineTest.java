package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import org.junit.jupiter.api.Test;

class AnalyzerPipelineTest {

    @Test
    void keepsBinaryContentAwayFromEveryAnalyzer() {
        RecordingCollector collected = new RecordingCollector();
        FileAnalyzer analyzer = mock(FileAnalyzer.class);
        when(analyzer.name()).thenReturn("fixture");
        when(analyzer.version()).thenReturn("1");
        when(analyzer.supports(any())).thenReturn(true);
        when(analyzer.contextCollector()).thenReturn(collected);
        AnalyzerPipeline pipeline = new AnalyzerPipeline(List.of(analyzer));
        IndexingFileInput textFile = input("src/App.java", "class App {}");
        IndexingFileInput nulFile = input("assets/data.bin", "prefix" + (char) 0 + "suffix");

        assertThat(pipeline.parserVersion(nulFile)).isEqualTo("unsupported");
        assertThat(pipeline.analyze(nulFile)).isEqualTo(FileAnalysisResult.empty());
        pipeline.prepareContext(List.of(textFile, nulFile));

        verify(analyzer, never()).supports(nulFile);
        verify(analyzer, never()).analyze(nulFile, RepositoryAnalysisContext.empty());
        assertThat(collected.files).containsExactly(textFile);
    }

    @Test
    void compactedVersionPreservesAnExplicitAbsenceOfArchitectureAnalyzers() {
        var chunks = mock(FileAnalyzer.class);
        when(chunks.name()).thenReturn("chunk-analyzer-" + "x".repeat(120));
        when(chunks.version()).thenReturn("1");
        when(chunks.supports(any())).thenReturn(true);
        when(chunks.contributesArchitectureFacts()).thenReturn(false);
        var pipeline = new AnalyzerPipeline(List.of(chunks));
        String version = pipeline.parserVersion(input("src/resource.unknown", "content"));
        assertThat(version.length()).isLessThanOrEqualTo(120);
        assertThat(pipeline.knownWithoutArchitectureFacts(version)).isTrue();
        assertThat(pipeline.knownWithoutArchitectureFacts("pipeline-sha256:" + "a".repeat(64))).isFalse();
        assertThat(pipeline.knownWithoutArchitectureFacts("non-architecture-sha256:incomplete")).isFalse();
    }

    @Test
    void offersEveryAcceptedFileToItsOwnCollectorInPathOrder() {
        RecordingCollector java = new RecordingCollector(path -> path.endsWith(".java"));
        RecordingCollector yaml = new RecordingCollector(path -> path.endsWith(".yml"));
        AnalyzerPipeline pipeline = new AnalyzerPipeline(List.of(
                analyzerNamed("java", java), analyzerNamed("yaml", yaml)));
        IndexingFileInput application = input("src/application.yml", "spring:");
        IndexingFileInput app = input("src/App.java", "class App {}");
        IndexingFileInput readme = input("README.md", "# fixture");

        RepositoryContextCollector collector = pipeline.contextCollector();

        assertThat(collector.accepts("src/App.java")).isTrue();
        assertThat(collector.accepts("src/application.yml")).isTrue();
        assertThat(collector.accepts("README.md")).isFalse();
        pipeline.prepareContext(List.of(readme, application, app));
        assertThat(java.files).containsExactly(app);
        assertThat(yaml.files).containsExactly(application);
    }

    private static FileAnalyzer analyzerNamed(String name, RepositoryContextCollector collector) {
        FileAnalyzer analyzer = mock(FileAnalyzer.class);
        when(analyzer.name()).thenReturn(name);
        when(analyzer.contextCollector()).thenReturn(collector);
        return analyzer;
    }

    /** Collector that keeps what it was offered so a streamed pass can be asserted on. */
    private static final class RecordingCollector implements RepositoryContextCollector {

        private final Predicate<String> accepted;
        private final List<IndexingFileInput> files = new ArrayList<>();

        private RecordingCollector() {
            this(path -> true);
        }

        private RecordingCollector(Predicate<String> accepted) {
            this.accepted = accepted;
        }

        @Override
        public boolean accepts(String path) {
            return accepted.test(path);
        }

        @Override
        public void add(IndexingFileInput file) {
            files.add(file);
        }

        @Override
        public RepositoryAnalysisContext build() {
            return RepositoryAnalysisContext.empty();
        }
    }

    private static IndexingFileInput input(String path, String content) {
        return new IndexingFileInput(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "main",
                path,
                "a".repeat(40),
                content);
    }
}
