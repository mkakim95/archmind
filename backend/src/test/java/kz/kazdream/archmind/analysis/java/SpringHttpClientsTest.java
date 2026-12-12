package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class SpringHttpClientsTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final JavaRestFileAnalyzer analyzer = new JavaRestFileAnalyzer();

    @Test
    void restClientCallsAreTypedScopedAndOrdered() throws IOException {
        var calls = analyze(fixture("RestClientFixture"));
        assertThat(calls).extracting(node -> attribute(node, "client"))
                .containsExactly("REST_CLIENT", "REST_CLIENT");
        assertThat(calls).extracting(node -> attribute(node, "httpMethod")).containsExactly("GET", "PUT");
        assertThat(calls).extracting(node -> attribute(node, "target"))
                .containsExactly("https://consumer-service/api/resources", "https://consumer-service/api/resources/{id}");
        assertThat(calls).extracting(node -> attribute(node, "requestType")).containsExactly("none", "Change");
        assertThat(calls).extracting(node -> attribute(node, "responseBodyType")).containsOnly("Resource");
        assertThat(calls.getFirst().evidence().startLine()).isEqualTo(12);
        assertThat(calls.getFirst().evidence().endLine()).isEqualTo(14);
    }

    @Test
    void onlyBoundClientContractsAreOutbound() throws IOException {
        var nodes = analyze(fixture("HttpInterfaceFixture"));
        var calls = nodes.stream().filter(node -> "HTTP_CLIENT_CALL".equals(attribute(node, "kind"))).toList();
        assertThat(calls).extracting(node -> attribute(node, "client"))
                .containsExactly("HTTP_INTERFACE", "HTTP_INTERFACE");
        assertThat(calls).extracting(node -> attribute(node, "httpMethod")).containsExactly("GET", "POST");
        assertThat(calls).extracting(node -> attribute(node, "target"))
                .containsOnly("https://consumer-service/api/resources");
        assertThat(calls.getLast().attributesJson()).contains("ResponseEntity<Resource>", "Change");
        assertThat(calls.getLast().evidence().startLine()).isEqualTo(16);
        assertThat(calls.getLast().evidence().endLine()).isEqualTo(17);
        assertThat(calls.getLast().evidence().origins()).anyMatch(origin -> origin.startLine() == 34);
        assertThat(nodes).filteredOn(node -> "HTTP_INTERFACE_CONTRACT".equals(attribute(node, "kind")))
                .singleElement().satisfies(node -> assertThat(node.displayName()).contains("LocalApi"));
    }

    @Test
    void unknownCustomizersAndUnrelatedFactoriesDoNotConfirmCalls() {
        var nodes = analyze("""
                import org.springframework.web.client.RestClient;
                import org.springframework.web.service.annotation.GetExchange;
                interface Api { @GetExchange("/ignored") String read(); }
                class Test {
                    RestClient client = RestClient.builder().baseUrl("https://wrong").apply(customizer).build();
                    void read(Other factory) {
                        factory.createClient(Api.class);
                        client.get().uri("/resources").retrieve().body(String.class);
                    }
                }
                """);
        assertThat(nodes).noneMatch(node -> node.attributesJson().contains("PENDING_LINKING"));
        assertThat(nodes).anyMatch(node -> node.attributesJson().contains("UNSUPPORTED_HTTP_CLIENT"));
        assertThat(nodes).noneMatch(node -> "HTTP_INTERFACE".equals(attribute(node, "client")));
    }

    @Test
    void sameLineCallsAreDistinctAndAbsoluteOverridesAreSanitized() {
        var calls = analyze("""
                import org.springframework.web.client.RestClient;
                class Example {
                    void read() {
                        var client = RestClient.create("https://user:password@wrong-service");
                        client.get().uri("/one").retrieve().toBodilessEntity(); client.get().uri("/one").retrieve().toBodilessEntity();
                        client.get().uri("https://consumer-service/api/resources?token=sensitive")
                                .retrieve().toBodilessEntity();
                    }
                }
                """);
        assertThat(calls).extracting(node -> attribute(node, "target"))
                .containsExactly("https://wrong-service/one", "https://wrong-service/one",
                        "https://consumer-service/api/resources");
        assertThat(calls.toString()).doesNotContain("password", "sensitive");
    }

    @Test
    void dynamicOverridesAndUnknownProxyFactoriesAreUnsupported() {
        var nodes = analyze("""
                import org.springframework.web.service.annotation.*;
                import org.springframework.web.service.invoker.HttpServiceProxyFactory;
                interface Api {
                    @GetExchange("/ignored") String read(java.net.URI override);
                    @GetExchange("/resource") String fetch();
                }
                class Test {
                    Api client(HttpServiceProxyFactory factory) {
                        return factory.createClient(Api.class);
                    }
                }
                """);
        assertThat(nodes).extracting(node -> attribute(node, "unresolvedReason"))
                .containsExactly("UNKNOWN_EXCHANGE", "UNKNOWN_PROXY_CONSTRUCTION");
    }

    @Test
    void inlineWebClientAdapterSupportsComposedVerbs() {
        var nodes = analyze("""
                import org.springframework.web.service.annotation.*;
                import org.springframework.web.service.invoker.HttpServiceProxyFactory;
                import org.springframework.web.reactive.function.client.support.WebClientAdapter;
                import org.springframework.web.reactive.function.client.WebClient;
                @HttpExchange("/api")
                interface Api {
                    @PatchExchange("/resources") String patch();
                }
                class Test {
                    Api client() {
                        return HttpServiceProxyFactory.builderFor(
                            WebClientAdapter.create(WebClient.create("https://consumer-service")))
                            .build().createClient(Api.class);
                    }
                }
                """);
        assertThat(nodes).singleElement().satisfies(node -> {
            assertThat(attribute(node, "target")).isEqualTo("https://consumer-service/api/resources");
            assertThat(attribute(node, "httpMethod")).isEqualTo("PATCH");
        });
    }

    @Test
    void singleUseBuilderKeepsConstructionEvidenceButMutationAndCustomizersBlockLinking() {
        var nodes = analyze("""
                import org.springframework.web.client.RestClient;
                class Example {
                    void read() {
                        RestClient.Builder builder = RestClient.builder().baseUrl("https://consumer-service");
                        RestClient client = builder.build();
                        client.get().uri("/api/resources").retrieve().body(String.class);
                    }
                    void modified() {
                        RestClient.Builder builder = RestClient.builder().baseUrl("https://wrong-service");
                        builder.apply(customizer);
                        RestClient client = builder.build();
                        client.get().uri("/api/resources").retrieve().body(String.class);
                        RestClient.builder().apply(customizer).build().get().uri("/api/other").retrieve().body(String.class);
                    }
                }
                """);
        assertThat(nodes).extracting(node -> attribute(node, "kind"))
                .containsExactly("HTTP_CLIENT_CALL", "UNSUPPORTED_HTTP_CLIENT", "UNSUPPORTED_HTTP_CLIENT");
        assertThat(attribute(nodes.getFirst(), "target")).isEqualTo("https://consumer-service/api/resources");
        assertThat(nodes.getFirst().evidence().origins()).anyMatch(origin -> origin.startLine() == 4);
    }

    @Test
    void unrelatedAnnotationsAndShadowedFactoryNamesNeverCreateCalls() {
        var nodes = analyze("""
                import org.springframework.web.service.annotation.*;
                import org.springframework.web.client.RestClient;
                import org.springframework.web.client.support.RestClientAdapter;
                import org.springframework.web.service.invoker.HttpServiceProxyFactory;
                @interface GetExchange { String value(); }
                interface Local {
                    @GetExchange("/local") String get();
                }
                interface Remote {
                    @PostExchange("/remote") String post();
                }
                class Factory {
                    Remote remote(Other HttpServiceProxyFactory) {
                        return HttpServiceProxyFactory.builderFor(
                            RestClientAdapter.create(RestClient.create("https://consumer-service")))
                            .build().createClient(Remote.class);
                    }
                }
                """);
        assertThat(nodes).singleElement().satisfies(node -> {
            assertThat(attribute(node, "kind")).isEqualTo("HTTP_INTERFACE_CONTRACT");
            assertThat(node.displayName()).contains("Remote");
        });
    }

    private List<AnalyzedNode> analyze(String source) {
        var file = new IndexingFileInput(UUID.randomUUID(), UUID.randomUUID(), "main", "Fixture.java",
                "a".repeat(40), source);
        var result = analyzer.analyze(file);
        assertThat(result.relations()).isEmpty();
        assertThat(result.inputs()).noneMatch(input -> input.namespace().equals(HttpBindingResolver.LOCAL));
        assertThat(analyzer.analyze(file)).isEqualTo(result);
        assertThat(result.nodes()).extracting(AnalyzedNode::stableKey).doesNotHaveDuplicates();
        return result.nodes();
    }

    private static String attribute(AnalyzedNode node, String key) {
        return JSON.readTree(node.attributesJson()).path(key).asString("");
    }

    private static String fixture(String name) throws IOException {
        try (var input = SpringHttpClientsTest.class.getResourceAsStream("/analysis/rest/" + name + ".java")) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
