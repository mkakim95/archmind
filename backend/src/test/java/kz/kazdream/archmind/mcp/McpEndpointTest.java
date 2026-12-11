package kz.kazdream.archmind.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.diagram.application.port.in.LandscapeDiagramUseCase;
import kz.kazdream.archmind.impact.application.ImpactAnalysis;
import kz.kazdream.archmind.impact.application.ImpactReadPort;
import kz.kazdream.archmind.retrieval.application.port.in.FactLookup;
import kz.kazdream.archmind.retrieval.application.port.in.HybridRetrievalUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.function.RouterFunction;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class McpEndpointTest {
    private static final String TOKEN = "fixture-only-0123456789abcdef0123456789";
    private final JsonMapper json = JsonMapper.builder().build();
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private final FactLookup facts = mock(FactLookup.class);
    private final ImpactAnalysis impact = mock(ImpactAnalysis.class);
    private MockMvc http;

    @BeforeEach
    void start() {
        context.setEnvironment(new MockEnvironment().withProperty("archmind.mcp.enabled", "true")
                .withProperty("archmind.mcp.token", TOKEN));
        context.registerBean(tools.jackson.databind.ObjectMapper.class, () -> json);
        context.registerBean(FactLookup.class, () -> facts);
        context.registerBean(HybridRetrievalUseCase.class, () -> mock(HybridRetrievalUseCase.class));
        context.registerBean(LandscapeDiagramUseCase.class, () -> mock(LandscapeDiagramUseCase.class));
        context.registerBean(ImpactAnalysis.class, () -> impact);
        context.registerBean(ServiceCatalogUseCase.class, () -> mock(ServiceCatalogUseCase.class));
        context.scan("kz.kazdream.archmind.mcp");
        context.refresh();
        var routes = context.getBeansOfType(RouterFunction.class);
        assertThat(routes).as("MCP HTTP endpoint").hasSize(1);
        http = MockMvcBuilders.routerFunctions(routes.values().iterator().next()).build();
    }

    @AfterEach
    void stop() {
        context.close();
    }

    @Test
    void requiresMachineCredentialAndRejectsBrowserOrigins() throws Exception {
        http.perform(request("tools/list", Map.of())).andExpect(status().isUnauthorized());
        http.perform(request("tools/list", Map.of()).header("Authorization", "Bearer wrong"))
                .andExpect(status().isUnauthorized());
        http.perform(authorized("tools/list", Map.of()).header("Origin", "https://example.invalid"))
                .andExpect(status().isForbidden());
    }

    @Test
    void negotiatesProtocolAndAdvertisesOnlyReadOperations() throws Exception {
        var init = rpc("initialize", Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "ide", "version", "1")));
        assertThat(init.at("/result/serverInfo/name").asString()).isEqualTo("ArchMind");
        var tools = rpc("tools/list", Map.of()).at("/result/tools");
        assertThat(tools).extracting(node -> node.path("name").asString()).containsExactlyInAnyOrder(
                "list_services", "search_facts", "verified_graph", "resolve_impact", "analyze_impact",
                "impact_paths", "hybrid_retrieval");
        assertThat(tools).allSatisfy(tool -> assertThat(tool.at("/annotations/readOnlyHint").asBoolean()).isTrue());
    }

    @Test
    void searchReturnsImmutableSourceCoordinatesOverTheWire() throws Exception {
        var id = UUID.randomUUID();
        var source = new FactLookup.Source("a".repeat(40), "src/Resource", 7, 11, null);
        when(facts.search("resource", 0)).thenReturn(new FactLookup.Page(List.of(
                new FactLookup.Fact(id, "SYMBOL", "resource", id, "source-service", id, source, List.of())), false));
        var result = rpc("tools/call", Map.of("name", "search_facts", "arguments", Map.of("query", "resource")));
        assertThat(result.at("/result/structuredContent/items/0/source/commitSha").asString())
                .isEqualTo("a".repeat(40));
        var item = json.readTree(result.at("/result/content/0/text").asString()).at("/items/0");
        assertThat(item.path("source")).isEqualTo(json.valueToTree(source));
        assertThat(item.path("repositoryId").asString()).isEqualTo(id.toString());
    }

    @Test
    void invalidScopeIsAnErrorRatherThanAnUnscopedSearch() throws Exception {
        var result = rpc("tools/call", Map.of("name", "hybrid_retrieval",
                "arguments", Map.of("query", "resource", "serviceIds", List.of())));
        assertThat(result.at("/result/isError").asBoolean()).isTrue();
    }

    @Test
    void impactPathsKeepRevisionPaginationCandidateGapsAndSourceEvidence() throws Exception {
        var service = UUID.randomUUID();
        var resource = UUID.randomUUID();
        var revision = "b".repeat(64);
        var evidence = new ImpactReadPort.Evidence(UUID.randomUUID(), "consumer-repo", "a".repeat(40),
                "src/Consumer", 10, 14, null);
        var step = new ImpactAnalysis.Step(service, "consumer-service", resource, "resource.changed",
                "CONSUMES_EVENT", true, List.of(evidence));
        when(impact.paths(resource, service, revision, "previous", 2)).thenReturn(new ImpactAnalysis.Paths(
                List.of(new ImpactAnalysis.Path("CANDIDATE", List.of(step))), "next", true));

        var result = rpc("tools/call", Map.of("name", "impact_paths", "arguments", Map.of(
                "resourceId", resource, "serviceId", service, "revision", revision, "cursor", "previous", "limit", 2)))
                .at("/result/structuredContent");
        assertThat(result.path("nextCursor").asString()).isEqualTo("next");
        assertThat(result.path("truncated").asBoolean()).isTrue();
        assertThat(result.at("/paths/0/status").asString()).isEqualTo("CANDIDATE");
        assertThat(result.at("/paths/0/steps/0/gapBefore").asBoolean()).isTrue();
        assertThat(result.at("/paths/0/steps/0/evidence/0/repositoryId").asString())
                .isEqualTo(evidence.repositoryId().toString());
    }

    @Test
    void unsupportedVersionIsRejectedAndDisabledConfigurationRegistersNoRoutes() throws Exception {
        http.perform(authorized("tools/list", Map.of()).header("MCP-Protocol-Version", "unknown"))
                .andExpect(status().isBadRequest());
        try (var disabled = new AnnotationConfigApplicationContext()) {
            disabled.setEnvironment(new MockEnvironment());
            disabled.scan("kz.kazdream.archmind.mcp");
            disabled.refresh();
            assertThat(disabled.getBeansOfType(RouterFunction.class)).isEmpty();
        }
    }

    private JsonNode rpc(String method, Map<String, ?> params) throws Exception {
        return json.readTree(http.perform(authorized(method, params)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private MockHttpServletRequestBuilder authorized(String method, Map<String, ?> params) {
        return request(method, params).header("Authorization", "Bearer " + TOKEN);
    }

    private MockHttpServletRequestBuilder request(String method, Map<String, ?> params) {
        return post("/mcp").accept("application/json", "text/event-stream").contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params)));
    }
}
