package kz.kazdream.archmind.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kz.kazdream.archmind.diagram.application.DiagramRequestException;
import kz.kazdream.archmind.diagram.application.port.in.LandscapeDiagramUseCase;
import kz.kazdream.archmind.diagram.domain.DiagramType;
import kz.kazdream.archmind.impact.application.ImpactAnalysis;
import kz.kazdream.archmind.retrieval.application.port.in.FactLookup;
import kz.kazdream.archmind.retrieval.application.port.in.HybridRetrievalUseCase;
import kz.kazdream.archmind.retrieval.domain.RetrievalRequest;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogView;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "archmind.mcp.enabled", havingValue = "true")
public class ArchitectureTools {
    private static final Logger LOG = LoggerFactory.getLogger(ArchitectureTools.class);
    private final ServiceCatalogUseCase catalog;
    private final FactLookup facts;
    private final LandscapeDiagramUseCase graphs;
    private final ImpactAnalysis impact;
    private final HybridRetrievalUseCase retrieval;
    private final ObjectMapper json;

    public ArchitectureTools(ServiceCatalogUseCase catalog, FactLookup facts, LandscapeDiagramUseCase graphs,
                             ImpactAnalysis impact, HybridRetrievalUseCase retrieval, ObjectMapper json) {
        this.catalog = catalog;
        this.facts = facts;
        this.graphs = graphs;
        this.impact = impact;
        this.retrieval = retrieval;
        this.json = json;
    }

    @McpTool(name = "list_services", description = "Discover active service IDs, indexed branches and commits. "
            + "Pass nextOffset to read the next page.", annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false))
    public CallToolResult services(@McpToolParam(required = false) Integer offset) {
        int start = offset(offset);
        return read(() -> {
            var services = catalog.list().stream().filter(ServiceCatalogView::active).skip(start).limit(51)
                    .map(s -> new Service(s.id(), s.name(), s.indexedBranch(), s.lastIndexedCommit())).toList();
            return new ServicePage(services.stream().limit(50).toList(), services.size() > 50 ? start + 50 : null);
        });
    }

    @McpTool(name = "search_facts", description = "Search published facts by literal name across active services. "
            + "Returns source coordinates and service/fact IDs for resolve_impact. If hasMore, advance offset "
            + "by the number of items received.", annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false))
    public CallToolResult search(String query, @McpToolParam(required = false) Integer offset) {
        String literal = text(query, 256);
        int start = offset(offset);
        return read(() -> facts.search(literal, start));
    }

    @McpTool(name = "verified_graph", description = "Read the verified interaction graph for 1–50 active services, "
            + "including edge evidence, truncation and projection availability. An empty ready projection has no "
            + "matching edges.", annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false))
    public CallToolResult graph(List<UUID> serviceIds) {
        var scope = scope(serviceIds);
        return read(() -> graphs.landscape(scope, DiagramType.COMBINED, null, 1)
                .<Object>map(graph -> graph).orElseGet(() -> Map.of("status", "NO_MATCHING_EDGES")));
    }

    @McpTool(name = "resolve_impact", description = "Resolve a serviceId and factId from search_facts into "
            + "impact resource IDs, or return the reason none are available.", annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false))
    public CallToolResult resolve(UUID serviceId, UUID factId) {
        require(serviceId != null && factId != null, "Provide serviceId and factId");
        return read(() -> impact.resolve(serviceId, List.of(factId)));
    }

    @McpTool(name = "analyze_impact", description = "List services affected by a resolved resourceId, with coverage, "
            + "confirmed/candidate status, revision and nextCursor. Limit defaults to 50 (1–100).",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false))
    public CallToolResult analyze(UUID resourceId, @McpToolParam(required = false) String cursor,
                                  @McpToolParam(required = false) Integer limit) {
        require(resourceId != null, "Provide resourceId");
        return read(() -> impact.analyze(resourceId, cursor, limit == null ? 50 : limit));
    }

    @McpTool(name = "impact_paths", description = "Trace an affected service at the revision from analyze_impact. "
            + "Returns path steps with evidence, candidate gaps and nextCursor. Limit defaults to 10 (1–100). "
            + "Repeat analyze_impact if the revision changes.", annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false))
    public CallToolResult paths(UUID resourceId, UUID serviceId, String revision,
                                @McpToolParam(required = false) String cursor, @McpToolParam(required = false) Integer limit) {
        require(resourceId != null && serviceId != null && revision != null && revision.matches("[a-f0-9]{64}"),
                "Provide resourceId, serviceId and the analysis revision");
        return read(() -> impact.paths(resourceId, serviceId, revision, cursor, limit == null ? 10 : limit));
    }

    @McpTool(name = "hybrid_retrieval", description = "Retrieve structured, lexical and available semantic evidence "
            + "for a question in 1–50 selected services. Returns ranked results, source citations and available paths. "
            + "Limit defaults to 20 (1–100).", annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false))
    public CallToolResult retrieve(String query, List<UUID> serviceIds, @McpToolParam(required = false) Integer limit) {
        var request = new RetrievalRequest(text(query, 4000), scope(serviceIds), limit == null ? 20 : limit, 24_000);
        return read(() -> retrieval.retrieve(request));
    }

    private CallToolResult read(Supplier<Object> operation) {
        try {
            var result = operation.get();
            return CallToolResult.builder().structuredContent(result).addTextContent(json.writeValueAsString(result)).build();
        } catch (ResponseStatusException expected) {
            return error(expected.getReason());
        } catch (DiagramRequestException expected) {
            return error(expected.getMessage());
        } catch (RuntimeException failure) {
            LOG.error("MCP architecture query failed", failure);
            return error("ArchMind could not complete the query");
        }
    }

    private static CallToolResult error(String message) {
        return CallToolResult.builder().isError(true).addTextContent(message).build();
    }

    private static Set<UUID> scope(List<UUID> ids) {
        require(ids != null && !ids.isEmpty() && ids.size() <= 50 && ids.stream().noneMatch(Objects::isNull),
                "Provide between 1 and 50 serviceIds");
        return Set.copyOf(ids);
    }

    private static String text(String value, int max) {
        require(value != null && !value.isBlank() && value.length() <= max,
                "Provide a nonblank query of at most " + max + " characters");
        return value.strip();
    }

    private static int offset(Integer value) {
        require(value == null || value >= 0, "Offset must be nonnegative");
        return value == null ? 0 : value;
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalArgumentException(message);
        }
    }

    public record Service(UUID id, String name, String indexedBranch, String lastIndexedCommit) {}
    public record ServicePage(List<Service> items, Integer nextOffset) {}
}
