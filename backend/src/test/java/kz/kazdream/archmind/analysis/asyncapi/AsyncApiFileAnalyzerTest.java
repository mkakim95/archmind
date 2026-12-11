package kz.kazdream.archmind.analysis.asyncapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class AsyncApiFileAnalyzerTest {

    private final ObjectMapper json = new ObjectMapper();
    private final UUID service = UUID.randomUUID();
    private final AsyncApiFileAnalyzer analyzer = new AsyncApiFileAnalyzer();
    private final AnalyzerPipeline pipeline = new AnalyzerPipeline(List.of(analyzer));

    @Test
    void identicalAlternativesShareOneIdentityAndCountEachDistinctSupportingRange() {
        UUID repository = UUID.randomUUID();
        String contract = """
                asyncapi: 2.6.0
                channels:
                  records:
                    subscribe:
                      operationId: sendRecord
                      message:
                        oneOf:
                          - {$ref: './definitions.json#/first'}
                          - {$ref: './definitions.json#/second'}
                """;
        var root = file(repository, "contracts/API.YAML", contract);
        var definitions = file(repository, "contracts/definitions.json", """
                {
                  "first": {"name": "Record"},
                  "second": {"name": "Record"}
                }
                """);
        var otherRepository = UUID.randomUUID();
        var otherRoot = file(otherRepository, root.path(), contract);
        var otherDefinitions = file(otherRepository, definitions.path(), definitions.content());

        var context = pipeline.prepareContext(List.of(definitions, root));
        var rootNodes = pipeline.analyze(root, context).nodes();
        var definitionNodes = pipeline.analyze(definitions, context).nodes();
        var nodes = Stream.concat(rootNodes.stream(), definitionNodes.stream()).toList();
        var otherContext = pipeline.prepareContext(List.of(otherRoot, otherDefinitions));

        assertThat(analyzer.supports(root)).isTrue();
        assertThat(rootNodes).isNotEmpty();
        assertThat(definitionNodes).extracting(node -> node.evidence().startLine()).contains(2, 3);
        assertThat(nodes).extracting(AnalyzedNode::stableKey).containsOnly(nodes.getFirst().stableKey());
        assertThat(nodes).extracting(node -> node.evidence().fingerprint()).doesNotHaveDuplicates();
        assertThat(nodes).allMatch(node -> json.readTree(node.attributesJson()).path("sourceCount").asInt() == nodes.size());
        assertThat(pipeline.analyze(otherRoot, otherContext).nodes().getFirst().stableKey())
                .isNotEqualTo(nodes.getFirst().stableKey());
        assertThat(pipeline.analyze(otherRoot, context).nodes()).isEmpty();
        var nextCommit = new IndexingFileInput(service, repository, "main", root.path(), "b".repeat(40), contract);
        assertThat(pipeline.analyze(nextCommit, context).nodes()).isEmpty();
        assertThatIllegalArgumentException().isThrownBy(() -> pipeline.prepareContext(List.of(root, otherDefinitions)));
        assertThatIllegalArgumentException().isThrownBy(() -> pipeline.prepareContext(List.of(nextCommit, definitions)));
        assertThat(analyzer.supports(definitions)).isFalse();
        assertThat(analyzer.analyze(definitions).nodes()).isEmpty();
    }

    private IndexingFileInput file(UUID repository, String path, String content) {
        return new IndexingFileInput(service, repository, "main", path, "a".repeat(40), content);
    }
}
