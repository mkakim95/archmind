package kz.kazdream.archmind.capability.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.*;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Journey;
import kz.kazdream.archmind.environment.application.port.out.EnvironmentAnalyzer.Fact;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import org.junit.jupiter.api.Test;

class HttpJourneyResolverTest {
    private final List<Fact> facts = new ArrayList<>();
    private final Map<UUID, String> names = new HashMap<>();

    private UUID add(String name) {
        UUID id = UUID.randomUUID();
        names.put(id, name);
        fact(id, "HTTP_IDENTITY", Map.of("name", name));
        return id;
    }

    private void fact(UUID id, String kind, Map<String, Object> attrs) {
        facts.add(new Fact(id, kind, attrs, List.of(new Origin(id, "a".repeat(40),
                "source", 1, 3, "fixture", "1"))));
    }

    private void call() {
        fact(add("source"), "HTTP_CLIENT_CALL",
                Map.of("httpMethod", "GET", "path", "/items/7", "targetIdentity", "node0"));
    }

    private void handler(UUID id) {
        fact(id, "API_ENDPOINT", Map.of("httpMethod", "GET", "path", "/items/{id}", "pathResolved", true));
    }

    private void route(UUID id, String target) {
        fact(id, "HTTP_ROUTE", Map.of("routeId", "forward", "order", 0, "destination", "lb://" + target,
                "predicates", List.of(Map.of("operation", "PATH", "argument", "/items/**", "line", 2)),
                "transformations", List.of()));
    }

    private Journey resolve() {
        return new HttpJourneyResolver(facts, names).resolve().getFirst();
    }

    @Test void requiresUniqueServiceAndHandlerAndRejectsShortcuts() {
        call();
        var target = add("node0");
        assertThat(resolve().reason()).isEqualTo("MISSING_HANDLER");
        handler(target);
        assertThat(resolve().confirmed()).isTrue();
        handler(target);
        assertThat(resolve().reason()).isEqualTo("AMBIGUOUS_HANDLER");
        route(target, "other");
        assertThat(resolve().confirmed()).isFalse();
        add("NODE0");
        assertThat(resolve().reason()).isEqualTo("AMBIGUOUS_TARGET");
    }

    @Test void reportsOverlapsAndCycles() {
        call();
        var gateway = add("node0");
        route(gateway, "node0");
        assertThat(resolve().reason()).isEqualTo("ROUTE_CYCLE");
        route(gateway, "node1");
        assertThat(resolve().reason()).isEqualTo("AMBIGUOUS_ROUTE");
    }

    @Test void sixTransitionsAreAllowedAndTheSeventhIsTruncated() {
        call();
        for (int i = 0; i < 6; i++) route(add("node" + i), "node" + (i + 1));
        var target = add("node6");
        handler(target);
        var path = resolve();
        assertThat(path.confirmed()).isTrue();
        assertThat(path.steps()).hasSize(8);
        Collections.reverse(facts);
        assertThat(resolve()).isEqualTo(path);
        facts.removeIf(f -> f.kind().equals("API_ENDPOINT"));
        route(target, "node7");
        handler(add("node7"));
        assertThat(resolve().reason()).isEqualTo("ROUTE_LIMIT");
    }

    @Test void documentationAndUnsupportedClientsCannotProveCalls() {
        fact(add("source"), "UNSUPPORTED_HTTP_CLIENT", Map.of());
        fact(add("node0"), "OPENAPI_OPERATION", Map.of("httpMethod", "GET", "path", "/items/7"));
        assertThat(new HttpJourneyResolver(facts, names).resolve()).isEmpty();
    }
}
