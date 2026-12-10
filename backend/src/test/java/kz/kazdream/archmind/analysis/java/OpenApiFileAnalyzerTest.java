package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class OpenApiFileAnalyzerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void extractsOpenApiOperationsWithSchemaTypesAndLineEvidence() throws Exception {
        OpenApiFileAnalyzer analyzer = new OpenApiFileAnalyzer();
        String content = fixture("analysis/rest/openapi-orders.yaml");
        IndexingFileInput input = new IndexingFileInput(
                UUID.fromString("10000000-0000-0000-0000-000000000001"),
                UUID.fromString("20000000-0000-0000-0000-000000000001"),
                "main",
                "docs/openapi-orders.yaml",
                "b".repeat(40),
                content);

        assertThat(analyzer.supports(new IndexingFileInput(
                        input.serviceId(),
                        input.repositoryId(),
                        input.branch(),
                        "docs/api-contract.yaml",
                        input.commitSha(),
                        input.content())))
                .isTrue();

        var result = analyzer.analyze(input);

        assertThat(result.nodes()).filteredOn(node -> node.type() == NodeType.API_ENDPOINT).hasSize(2);
        var create = result.nodes().stream()
                .filter(node -> node.stableKey().equals("api:POST:/api/v1/orders"))
                .findFirst()
                .orElseThrow();
        JsonNode attributes = JSON.readTree(create.attributesJson());
        assertThat(attributes.get("requestType").asString()).isEqualTo("CreateOrderRequest");
        assertThat(attributes.get("responseType").asString()).isEqualTo("OrderResponse");
        assertThat(create.evidence().startLine()).isEqualTo(7);
        assertThat(result.nodes())
                .filteredOn(node -> node.stableKey().equals("api:GET:/api/v1/orders/{id}"))
                .anySatisfy(node -> assertThat(node.attributesJson()).contains("List<OrderResponse>"));
        assertThat(result.relations()).filteredOn(relation -> relation.type() == RelationType.EXPOSES_API)
                .hasSize(2);
        assertThat(analyzer.analyze(input)).isEqualTo(result);

        var codeResult = new JavaRestFileAnalyzer()
                .analyze(new IndexingFileInput(
                        input.serviceId(),
                        input.repositoryId(),
                        input.branch(),
                        "src/main/java/fixtures/ControllerFixture.java",
                        input.commitSha(),
                        fixture("analysis/rest/ControllerFixture.java")));
        var codeEndpoint = codeResult.nodes().stream()
                .filter(node -> node.stableKey().equals(create.stableKey()))
                .findFirst()
                .orElseThrow();
        assertThat(codeEndpoint.evidence().analyzerName()).isEqualTo("java-rest");
        assertThat(create.evidence().analyzerName()).isEqualTo("openapi-rest");
        assertThat(codeEndpoint.attributesJson()).contains("ResponseEntity<List<OrderResponse>>");
        assertThat(create.attributesJson()).contains("OrderResponse");
    }

    private static String fixture(String path) throws IOException {
        try (InputStream input = OpenApiFileAnalyzerTest.class.getClassLoader().getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("missing fixture " + path);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
