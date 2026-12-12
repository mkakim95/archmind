package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiFileAnalyzer;
import kz.kazdream.archmind.analysis.java.JavaEventDataFileAnalyzer;
import kz.kazdream.archmind.analysis.java.JavaRestFileAnalyzer;
import kz.kazdream.archmind.analysis.java.OpenApiFileAnalyzer;
import kz.kazdream.archmind.analysis.java.SpringConfigurationFileAnalyzer;
import kz.kazdream.archmind.analysis.sql.SqlSchemaFileAnalyzer;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.junit.jupiter.api.Test;

class ConcurrentAnalysisTest {

    @Test
    void sharedAnalyzersMatchIsolatedRunsForIdenticalPaths() throws Exception {
        var a = new Repository(UUID.randomUUID(), UUID.randomUUID(), "a", true);
        var b = new Repository(UUID.randomUUID(), UUID.randomUUID(), "b", false);
        var expectedA = a.analyze(pipeline(), new CyclicBarrier(1));
        var expectedB = b.analyze(pipeline(), new CyclicBarrier(1));
        var shared = pipeline();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int iteration = 0; iteration < 20; iteration++) {
                var start = new CyclicBarrier(2);
                var left = pool.submit(() -> a.analyze(shared, start));
                var right = pool.submit(() -> b.analyze(shared, start));
                assertThat(left.get(10, TimeUnit.SECONDS)).isEqualTo(expectedA);
                assertThat(right.get(10, TimeUnit.SECONDS)).isEqualTo(expectedB);
            }
        }
    }

    private static AnalyzerPipeline pipeline() {
        return new AnalyzerPipeline(List.of(new SpringConfigurationFileAnalyzer(),
                new JavaRestFileAnalyzer(), new JavaEventDataFileAnalyzer(),
                new OpenApiFileAnalyzer(), new AsyncApiFileAnalyzer(), new SqlSchemaFileAnalyzer()));
    }

    private record Repository(UUID service, UUID id, String suffix, boolean extraInputs) {
        IndexingFileInput file(String path, String content) {
            return new IndexingFileInput(service, id, "main", path, suffix.repeat(40), content);
        }

        List<FileAnalysisResult> analyze(AnalyzerPipeline pipeline, CyclicBarrier start) throws Exception {
            var source = file("Resource.java", """
                    import org.springframework.web.bind.annotation.RestController;
                    import org.springframework.web.bind.annotation.GetMapping;
                    import org.springframework.kafka.annotation.KafkaListener;
                    @RestController class Resource {
                        @GetMapping("/resources/%s") String get() { return ""; }
                        @KafkaListener(topics = "${events.resource.topic}") void receive(String payload) {}
                    }
                    """.formatted(suffix));
            var config = file("application.properties", "events.resource.topic=resource.changed." + suffix);
            var contract = file("openapi.yaml", """
                    openapi: 3.0.0
                    paths:
                      /items/%s:
                        get:
                          operationId: fetch
                          responses:
                            '200':
                              description: resource %s
                    """.formatted(suffix, suffix));
            var files = List.of(source, contract, config);
            start.await(5, TimeUnit.SECONDS);
            var context = pipeline.prepareContext(files);
            start.await(5, TimeUnit.SECONDS);
            var java = pipeline.analyze(source, context);
            start.await(5, TimeUnit.SECONDS);
            var api = pipeline.analyze(contract, context);
            assertThat(java.nodes()).extracting(AnalyzedNode::displayName)
                    .contains("GET /resources/" + suffix, "resource.changed." + suffix);
            assertThat(api.nodes()).extracting(AnalyzedNode::displayName).contains("GET /items/" + suffix);
            if (extraInputs) {
                assertThat(pipeline.analyze(file("data.unknown", "unsupported"), context))
                        .isEqualTo(FileAnalysisResult.empty());
                assertThatThrownBy(() -> pipeline.analyze(file("broken-openapi.yaml", "openapi: ["), context))
                        .isInstanceOf(IllegalArgumentException.class).hasMessage("Cannot parse API declaration");
            }
            return List.of(java, api, pipeline.analyze(config, context));
        }
    }
}
