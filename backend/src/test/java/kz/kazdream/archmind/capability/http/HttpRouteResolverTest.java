package kz.kazdream.archmind.capability.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.capability.http.HttpRouteResolver.Route;
import kz.kazdream.archmind.capability.http.HttpRouteResolver.Step;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import org.junit.jupiter.api.Test;

class HttpRouteResolverTest {
    private final HttpRouteResolver resolver = new HttpRouteResolver();
    private final Origin origin = new Origin(UUID.randomUUID(), "a".repeat(40), "routes.yml", 1, 9, "test", "1");

    @Test
    void usesOrderRegardlessOfInputOrderAndRejectsTies() {
        var a = route("a", 0);
        var b = route("b", 1);
        assertThat(resolve(a, b)).isEqualTo(resolve(b, a));
        assertThat(resolve(b, a).route()).isEqualTo(a);
        assertThat(resolve(a, route("c", 0)).reason()).isEqualTo("AMBIGUOUS_ROUTE");
        assertThat(resolve(a, route("c", null)).confirmed()).isFalse();
    }

    @Test
    void appliesOrderedFiltersAndNamedCaptures() {
        var decision = resolve(route("a", 0, new Step("SET_PATH", "/v1/{id}", 4),
                new Step("STRIP_PREFIX", "1", 5), new Step("PREFIX_PATH", "/api/resources", 6)));
        assertThat(decision.effectivePath()).isEqualTo("/api/resources/7");
        assertThat(decision.targetIdentity()).isEqualTo("consumer-service");
        assertThat(resolve(route("a", 0, new Step("SET_PATH", "/v1/{unknown}", 4))).confirmed()).isFalse();
    }

    @Test
    void refusesUnsafePathsUnknownFiltersAndUnresolvedDestinations() {
        var a = route("a", 0);
        for (String path : List.of("/edge/%2f", "/edge/..", "/edge//7", "/edge/x;y")) {
            assertThat(resolver.resolve("GET", path, List.of(a)).confirmed()).isFalse();
        }
        for (String destination : List.of("", "http://user@consumer-service", "lb://${TARGET}", "file:///local")) {
            assertThat(resolve(a.withDestination(destination, List.of())).confirmed()).isFalse();
        }
        assertThat(resolve(route("a", 0, new Step("UNSUPPORTED", "", 4))).confirmed()).isFalse();
    }

    @Test
    void anUnknownHigherPriorityPredicateCannotBeSkipped() {
        var known = route("a", 1);
        var otherOrigin = new Origin(origin.repositoryId(), origin.commitSha(), "other.yml", 1, 8, "test", "1");
        var unknown = new Route("other", 0, "https://consumer-service", "destination",
                List.of(new Step("PATH", "/edge/**", 3), new Step("UNSUPPORTED", "", 4)),
                List.of(), List.of(otherOrigin));
        assertThat(resolve(known, unknown).reason()).isEqualTo("UNSUPPORTED_ROUTE");
        var tie = route("a", 0);
        assertThat(resolve(tie, unknown)).isEqualTo(resolve(unknown, tie));
        assertThat(resolve(tie, unknown).origins()).containsExactlyInAnyOrder(origin, otherOrigin);
        assertThat(resolve(route("a", -1), unknown).confirmed()).isTrue();
    }

    @Test
    void preservesLiteralSegmentBoundariesAndDoesNotGuessAnUnknownSegment() {
        var exact = new Route("literal", 0, "http://consumer-service", "destination",
                List.of(new Step("PATH", "/edge/7/**", 3)), List.of(), List.of(origin));
        assertThat(resolve(exact).confirmed()).isTrue();
        assertThat(resolver.resolve("GET", "/edge/70", List.of(exact)).reason()).isEqualTo("NO_MATCHING_ROUTE");
        assertThat(resolver.resolve("GET", "/edge/{id}", List.of(exact)).confirmed()).isFalse();
    }

    private HttpRouteResolver.Decision resolve(Route... routes) {
        return resolver.resolve("GET", "/edge/7", List.of(routes));
    }

    private Route route(String id, Integer order, Step... filters) {
        return new Route(id, order, "lb://consumer-service", "destination",
                List.of(new Step("PATH", "/edge/{id}", 3)), List.of(filters), List.of(origin));
    }
}
