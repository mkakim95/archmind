package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.javaparser.JavaParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class JavaRestFileAnalyzerTest {

    private static final UUID SOURCE_SERVICE_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID REPOSITORY_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final String COMMIT = "a".repeat(40);
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void obtainsAFreshParserForEveryParse() {
        var parsers = new ArrayList<JavaParser>();
        var analyzer = new JavaRestFileAnalyzer(() -> {
            var parser = new JavaParser();
            parsers.add(parser);
            return parser;
        });
        assertThat(parsers).isEmpty();
        analyzer.analyze(input("First.java", "class First {}"));
        assertThat(parsers).hasSize(1);
        analyzer.analyze(input("Second.java", "class Second {}"));
        assertThat(parsers).hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    void preservesExternalIdentityAndCapabilityResultOrder() throws Exception {
        JavaRestFileAnalyzer analyzer = new JavaRestFileAnalyzer();
        IndexingFileInput file = input(
                "src/main/java/fixtures/HttpClientsFixture.java",
                fixture("analysis/rest/HttpClientsFixture.java"));

        assertThat(analyzer.name()).isEqualTo("java-rest");
        assertThat(analyzer.version()).isEqualTo("3.1.0");
        assertThat(new AnalyzerPipeline(List.of(analyzer)).parserVersion(file))
                .isEqualTo("java-rest@3.1.0");

        FileAnalysisResult result = analyzer.analyze(file);
        assertThat(AnalyzerPipeline.sha256(result.toString()))
                .isEqualTo("506d507c76851501bf8fef211649c3364c65b6b93468c126f00b1a293203718c");
        assertThat(result.nodes().stream()
                .filter(node -> node.type() == NodeType.CODE_SYMBOL)
                .map(JavaRestFileAnalyzerTest::capability)
                .toList())
                .containsExactly(
                        "OPENFEIGN",
                        "REST_TEMPLATE",
                        "REST_TEMPLATE",
                        "WEBCLIENT",
                        "WEBCLIENT",
                        "UNSUPPORTED_HTTP_CLIENT");
    }

    @Test
    void extractsControllerMappingsTypesEvidenceAndReducedConfidencePlaceholders() throws Exception {
        JavaRestFileAnalyzer analyzer = new JavaRestFileAnalyzer();

        FileAnalysisResult result = analyzer.analyze(input(
                "src/main/java/fixtures/ControllerFixture.java",
                fixture("analysis/rest/ControllerFixture.java")));

        var post = result.nodes().stream()
                .filter(node -> node.type() == NodeType.API_ENDPOINT)
                .filter(node -> node.stableKey().equals("api:POST:/api/v1/orders"))
                .findFirst()
                .orElseThrow();
        JsonNode postAttributes = JSON.readTree(post.attributesJson());
        assertThat(postAttributes.get("requestType").asString()).isEqualTo("CreateOrderRequest");
        assertThat(postAttributes.get("responseType").asString())
                .isEqualTo("ResponseEntity<List<OrderResponse>>");
        assertThat(postAttributes.get("responseBodyType").asString()).isEqualTo("List<OrderResponse>");
        assertThat(postAttributes.get("conditional").asBoolean()).isTrue();
        assertThat(post.evidence().startLine()).isEqualTo(15);
        assertThat(post.evidence().endLine()).isEqualTo(16);
        assertThat(post.evidence().confidence()).isEqualTo(0.85);

        var placeholder = result.nodes().stream()
                .filter(node -> node.type() == NodeType.API_ENDPOINT)
                .filter(node -> node.displayName().startsWith("GET "))
                .findFirst()
                .orElseThrow();
        assertThat(JSON.readTree(placeholder.attributesJson()).get("pathResolved").asBoolean()).isFalse();
        assertThat(placeholder.evidence().confidence()).isEqualTo(0.6);
        assertThat(result.relations()).filteredOn(relation -> relation.type() == RelationType.EXPOSES_API)
                .hasSize(2);

        assertThat(analyzer.analyze(input(
                "src/main/java/fixtures/ControllerFixture.java",
                fixture("analysis/rest/ControllerFixture.java"))))
                .isEqualTo(result);
    }

    @Test
    void retainsOutboundObservationsWithoutCreatingCrossServiceRelations() throws Exception {
        JavaRestFileAnalyzer analyzer = new JavaRestFileAnalyzer();

        FileAnalysisResult result = analyzer.analyze(input(
                "src/main/java/fixtures/HttpClientsFixture.java",
                fixture("analysis/rest/HttpClientsFixture.java")));

        assertThat(result.relations()).filteredOn(relation -> relation.type() == RelationType.CALLS_HTTP)
                .isEmpty();
        assertThat(result.nodes())
                .filteredOn(node -> node.type() == NodeType.CODE_SYMBOL)
                .anySatisfy(node -> {
                    JsonNode attributes = JSON.readTree(node.attributesJson());
                    assertThat(attributes.get("kind").asString()).isEqualTo("HTTP_CLIENT_CALL");
                    assertThat(attributes.get("targetStatus").asString()).isEqualTo("PENDING_LINKING");
                    assertThat(attributes.has("targetServiceId")).isFalse();
                })
                .anySatisfy(node -> {
                    JsonNode attributes = JSON.readTree(node.attributesJson());
                    assertThat(attributes.get("client").asString()).isEqualTo("REST_TEMPLATE");
                    assertThat(attributes.get("targetStatus").asString()).isEqualTo("UNRESOLVED");
                    assertThat(attributes.get("unresolvedReason").asString()).isEqualTo("DYNAMIC_TARGET");
                })
                .anySatisfy(node -> {
                    JsonNode attributes = JSON.readTree(node.attributesJson());
                    assertThat(attributes.get("kind").asString()).isEqualTo("UNSUPPORTED_HTTP_CLIENT");
                    assertThat(attributes.get("clientExtension").asString()).isEqualTo("okhttp");
                });
        assertThat(result.nodes())
                .filteredOn(node -> node.attributesJson().contains("WEBCLIENT"))
                .anySatisfy(node -> assertThat(node.attributesJson()).contains("CreateResource", "Resource"));
    }

    @Test
    void resolvesReceiverTypesAndConstantsOnlyWithinTheirLexicalScope() {
        var result = new JavaRestFileAnalyzer().analyze(input("Calls.java", """
                import org.springframework.web.client.RestTemplate;
                class Calls {
                    static final String URL = "https://first/resources";
                    RestTemplate client;
                    void run() { client.getForObject(URL, String.class); }
                    void shadow(Fake client) { client.getForObject(URL, String.class); }
                    void dynamic(String URL) { client.getForObject(URL, String.class); }
                }
                class Other {
                    static final String URL = "https://second/resources";
                    void run(RestTemplate client) { client.getForObject(URL, String.class); }
                    void unrelated(other.RestTemplate client) { client.getForObject(URL, String.class); }
                }
                """));
        assertThat(result.nodes()).hasSize(3);
        assertThat(result.nodes().getFirst().attributesJson()).contains("first/resources");
        assertThat(result.nodes().get(1).attributesJson()).contains("UNRESOLVED").doesNotContain("targetIdentity");
        assertThat(result.nodes().getLast().attributesJson()).contains("second/resources");
    }

    @Test
    void doesNotPromoteSameNamedCustomAnnotationsOrUrlText() {
        String source = """
                package fixtures;
                @interface RestController {}
                @interface GetMapping { String value(); }
                @RestController
                class NotSpring {
                    @GetMapping("/guessed") String text() {
                        return "https://unknown-service/guessed";
                    }
                }
                """;

        FileAnalysisResult result = new JavaRestFileAnalyzer()
                .analyze(input("src/main/java/fixtures/NotSpring.java", source));

        assertThat(result.nodes()).isEmpty();
        assertThat(result.relations()).isEmpty();
    }

    private static IndexingFileInput input(String path, String content) {
        return new IndexingFileInput(
                SOURCE_SERVICE_ID,
                REPOSITORY_ID,
                "main",
                path,
                COMMIT,
                content);
    }

    private static String capability(AnalyzedNode node) {
        try {
            JsonNode attributes = JSON.readTree(node.attributesJson());
            return attributes.has("client")
                    ? attributes.get("client").asString()
                    : attributes.get("kind").asString();
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static String fixture(String path) throws IOException {
        try (InputStream input = JavaRestFileAnalyzerTest.class.getClassLoader().getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("missing fixture " + path);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
