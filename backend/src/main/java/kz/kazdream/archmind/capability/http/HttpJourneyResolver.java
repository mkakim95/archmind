package kz.kazdream.archmind.capability.http;

import java.util.*;
import kz.kazdream.archmind.capability.http.HttpRouteResolver.Route;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Journey;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Step;
import kz.kazdream.archmind.environment.application.port.out.EnvironmentAnalyzer.Fact;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;

/** A fresh index per selected revision. Never consult the unscoped graph or infer a registry alias. */
public final class HttpJourneyResolver {
    private final Map<String, Map<UUID, List<Origin>>> identities = new HashMap<>();
    private final Map<UUID, List<Route>> routes = new HashMap<>();
    private final Map<UUID, List<Fact>> endpoints = new HashMap<>();
    private final Map<UUID, String> names;
    private final List<Fact> calls = new ArrayList<>();
    private final HttpRouteResolver resolver = new HttpRouteResolver();

    public HttpJourneyResolver(List<Fact> facts, Map<UUID, String> names) {
        this.names = names;
        for (var fact : facts) {
            switch (fact.kind()) {
                case "HTTP_IDENTITY" -> identities.computeIfAbsent(value(fact, "name").toLowerCase(Locale.ROOT),
                        ignored -> new HashMap<>()).computeIfAbsent(fact.service(), ignored -> new ArrayList<>())
                        .addAll(fact.origins());
                case "HTTP_CLIENT_CALL" -> calls.add(fact);
                case "API_ENDPOINT" -> endpoints.computeIfAbsent(fact.service(), ignored -> new ArrayList<>()).add(fact);
                case "HTTP_ROUTE" -> routes.computeIfAbsent(fact.service(), ignored -> new ArrayList<>())
                        .add(Route.from(fact.attributes(), fact.origins().getFirst())
                                .withDestination(value(fact, "destination"), fact.origins()));
            }
        }
    }

    public List<Journey> resolve() {
        return calls.stream().map(this::trace).toList();
    }

    private record Visit(UUID service, String route) {}

    private Journey trace(Fact call) {
        String method = value(call, "httpMethod");
        String path = value(call, "path");
        String target = value(call, "targetIdentity");
        var steps = new ArrayList<Step>();
        steps.add(step(call.service(), method, path, call.origins()));
        var visited = new HashSet<Visit>();
        if (target.isBlank() || !method.matches("GET|HEAD|POST|PUT|DELETE|PATCH|OPTIONS|TRACE")
                || !HttpRouteResolver.safePath(path)) return new Journey(false, "UNRESOLVED_CALL", steps);
        while (true) {
            var peers = identities.getOrDefault(target.toLowerCase(Locale.ROOT), Map.of());
            if (peers.size() != 1)
                return new Journey(false, peers.isEmpty() ? "UNKNOWN_TARGET" : "AMBIGUOUS_TARGET", steps);
            var id = peers.keySet().iterator().next();
            var support = new ArrayList<>(peers.get(id));
            String request = path;
            var handlers = endpoints.getOrDefault(id, List.of()).stream()
                    .filter(e -> method.equals(value(e, "httpMethod")))
                    .filter(e -> HttpTargetNormalization.pathsMatch(value(e, "path"), request)).toList();
            var candidates = routes.getOrDefault(id, List.of());
            var decision = resolver.resolve(method, path, candidates);
            support.addAll(decision.origins());
            if (candidates.isEmpty() || (!handlers.isEmpty() && "NO_MATCHING_ROUTE".equals(decision.reason()))) {
                handlers.forEach(h -> support.addAll(h.origins()));
                steps.add(step(id, method, path, support));
                if (handlers.isEmpty()) return new Journey(false, "MISSING_HANDLER", steps);
                if (handlers.size() != 1) return new Journey(false, "AMBIGUOUS_HANDLER", steps);
                var handler = handlers.getFirst().attributes();
                if (!Boolean.TRUE.equals(handler.get("pathResolved")) || Boolean.TRUE.equals(handler.get("conditional")))
                    return new Journey(false, "UNRESOLVED_HANDLER", steps);
                String pattern = value(handlers.getFirst(), "path");
                if (!HttpRouteResolver.safePath(pattern)) return new Journey(false, "UNSUPPORTED_PATH", steps);
                return new Journey(true, "MATCHED", steps, method + " " + pattern);
            }
            if (!decision.confirmed() || !handlers.isEmpty() || visited.size() >= 6
                    || !visited.add(new Visit(id, decision.route().id()))) {
                handlers.forEach(h -> support.addAll(h.origins()));
                steps.add(step(id, method, path, support));
                String reason = !handlers.isEmpty() ? "AMBIGUOUS_HANDLER" : !decision.confirmed() ? decision.reason()
                        : visited.size() >= 6 ? "ROUTE_LIMIT" : "ROUTE_CYCLE";
                return new Journey(false, reason, steps);
            }
            path = decision.effectivePath();
            steps.add(step(id, method, path, support));
            target = decision.targetIdentity();
        }
    }

    private Step step(UUID id, String method, String path, List<Origin> origins) {
        return new Step(id, names.getOrDefault(id, id.toString()), method, HttpRouteResolver.safePath(path) ? path : "", origins);
    }

    private static String value(Fact fact, String key) {
        return fact.attributes().get(key) instanceof String s ? s : "";
    }
}
