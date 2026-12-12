package kz.kazdream.archmind.capability.http;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;

/** One request transition. Service identity and endpoint evidence belong to the selected scope. */
public final class HttpRouteResolver {
    private static final Pattern VARIABLE = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_]*)}");
    private static final Pattern SEGMENT = Pattern.compile("[a-zA-Z0-9._~-]+");
    private static final Set<String> VERBS = Set.of("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS", "TRACE");
    private static final int MAX_PATH = 4096;
    private static final Comparator<Origin> SOURCE_ORDER = Comparator.comparing(Origin::repositoryId)
            .thenComparing(Origin::commitSha).thenComparing(Origin::path)
            .thenComparingInt(Origin::startLine).thenComparingInt(Origin::endLine);

    public record Step(String operation, String argument, int line) {}

    public record Route(String id, Integer order, String destination, String destinationKey,
                        List<Step> predicates, List<Step> transformations, List<Origin> origins) {
        public Route {
            predicates = List.copyOf(predicates);
            transformations = List.copyOf(transformations);
            origins = origins.stream().distinct().toList();
        }

        public static Route from(Map<String, Object> attributes, Origin origin) {
            var predicates = steps(attributes.get("predicates"));
            var transformations = steps(attributes.get("transformations"));
            var origins = new ArrayList<>(List.of(origin));
            if (attributes.get("destinationLine") instanceof Number line) addLine(origins, origin, line.intValue());
            Stream.concat(predicates.stream(), transformations.stream())
                    .forEach(step -> addLine(origins, origin, step.line()));
            return new Route((String) attributes.get("routeId"),
                    attributes.get("order") instanceof Number n ? n.intValue() : null,
                    (String) attributes.get("destination"), (String) attributes.get("destinationKey"),
                    predicates, transformations, origins);
        }

        private static void addLine(List<Origin> origins, Origin origin, int line) {
            if (line >= origin.startLine() && line <= origin.endLine()) {
                origins.add(new Origin(origin.repositoryId(), origin.commitSha(), origin.path(), line, line,
                        origin.analyzerName(), origin.analyzerVersion()));
            }
        }

        private static List<Step> steps(Object raw) {
            if (!(raw instanceof List<?> items)) return List.of(new Step("UNSUPPORTED", "", 0));
            var result = new ArrayList<Step>();
            for (Object item : items) {
                if (item instanceof Map<?, ?> map && map.get("operation") instanceof String operation
                        && map.get("argument") instanceof String argument && map.get("line") instanceof Number line) {
                    result.add(new Step(operation, argument, line.intValue()));
                } else result.add(new Step("UNSUPPORTED", "", 0));
            }
            return result;
        }

        public Route withDestination(String value, List<Origin> additionalOrigins) {
            return new Route(id, order, value, destinationKey, predicates, transformations,
                    Stream.concat(origins.stream(), additionalOrigins.stream()).toList());
        }
    }

    public record Decision(boolean confirmed, String reason, String effectivePath, Route route,
                           List<Origin> origins, String targetIdentity) {}

    /** An unscoped link may exclude a collision from predicates, but cannot prove a route is active. */
    static boolean couldIntercept(String method, String path, Map<String, Object> attributes) {
        if (!safePath(path)) return true;
        return match(method, path, Route.steps(attributes.get("predicates"))) != null;
    }

    private record PredicateMatch(Map<String, String> variables, boolean supported) {}
    private record Match(Route route, PredicateMatch predicates) {}

    public Decision resolve(String method, String path, List<Route> routes) {
        if (method == null || !VERBS.contains(method) || !safePath(path)) {
            return new Decision(false, "UNSAFE_REQUEST", null, null, List.of(), null);
        }
        var matches = new ArrayList<Match>();
        for (var route : routes) {
            var match = match(method, path, route.predicates());
            if (match != null) matches.add(new Match(route, match));
        }
        if (matches.isEmpty()) return new Decision(false, "NO_MATCHING_ROUTE", null, null,
                routes.stream().flatMap(route -> route.origins().stream()).distinct().sorted(SOURCE_ORDER).toList(), null);
        if (matches.stream().anyMatch(m -> m.route().order() == null)) {
            if (matches.size() == 1) return reject(matches.getFirst().route(), "UNRESOLVED_ROUTE_ORDER");
            return ambiguous(matches);
        }
        matches.sort(Comparator.comparing(m -> m.route().order()));
        var first = matches.getFirst();
        var route = first.route();
        if (matches.size() > 1 && route.order().equals(matches.get(1).route().order())) return ambiguous(matches);
        if (!first.predicates().supported() || route.id() == null || route.id().isBlank() || route.origins().isEmpty()) {
            return reject(route, "UNSUPPORTED_ROUTE");
        }
        if (routes.stream().filter(item -> route.id().equals(item.id())).count() > 1) return ambiguous(matches);
        String target = target(route.destination());
        if (target == null) return reject(route, "UNRESOLVED_DESTINATION");
        for (var step : route.transformations()) {
            path = transform(path, step, first.predicates().variables());
            if (!safePath(path)) return reject(route, "UNSUPPORTED_TRANSFORMATION");
        }
        return new Decision(true, "MATCHED", path, route, route.origins(), target);
    }

    private static Decision ambiguous(List<Match> matches) {
        return new Decision(false, "AMBIGUOUS_ROUTE", null, null,
                matches.stream().flatMap(m -> m.route().origins().stream()).distinct().sorted(SOURCE_ORDER).toList(), null);
    }

    private static Decision reject(Route route, String reason) {
        return new Decision(false, reason, null, route, route.origins(), null);
    }

    // A known false conjunct excludes a route. Unknown conjuncts still compete for precedence.
    private static PredicateMatch match(String method, String path, List<Step> predicates) {
        var variables = new HashMap<String, String>();
        boolean supported = true;
        boolean hasPath = false;
        for (var step : predicates) {
            String value = step.argument();
            switch (step.operation()) {
                case "METHOD" -> {
                    var verbs = List.of(value.split(", *", -1));
                    if (!VERBS.containsAll(verbs)) supported = false;
                    else if (!verbs.contains(method)) return null;
                }
                case "PATH" -> {
                    if (hasPath || !patternSupported(value)) {
                        supported = false;
                        continue;
                    }
                    hasPath = true;
                    var parts = segments(path);
                    var pattern = segments(value);
                    boolean wildcard = value.endsWith("/**");
                    int count = pattern.length - (wildcard ? 1 : 0);
                    if (parts.length < count || (!wildcard && parts.length != count)) return null;
                    for (int i = 0; i < count; i++) {
                        var capture = VARIABLE.matcher(pattern[i]);
                        if (capture.matches()) {
                            if (variables.put(capture.group(1), parts[i]) != null) supported = false;
                        } else if (VARIABLE.matcher(parts[i]).matches()) {
                            // A caller template may at runtime hit this literal or another route.
                            supported = false;
                        } else if (!pattern[i].equals(parts[i])) return null;
                    }
                }
                default -> supported = false;
            }
        }
        return new PredicateMatch(variables, supported && hasPath);
    }

    private static boolean patternSupported(String value) {
        if (value.endsWith("/**")) value = value.substring(0, value.length() - 2);
        return safePath(value);
    }

    private static String[] segments(String path) {
        return path.equals("/") ? new String[0] : path.substring(1).split("/");
    }

    static boolean safePath(String path) {
        if (path == null || path.length() > MAX_PATH || !path.startsWith("/") || path.contains("//")) return false;
        for (String part : segments(path)) {
            if (part.equals(".") || part.equals("..")
                    || !(SEGMENT.matcher(part).matches() || VARIABLE.matcher(part).matches())) return false;
        }
        return true;
    }

    private static String transform(String path, Step step, Map<String, String> captures) {
        String value = step.argument();
        switch (step.operation()) {
            case "STRIP_PREFIX" -> {
                if (!value.matches("[0-9]{1,4}")) return null;
                for (int i = Integer.parseInt(value); i > 0; i--) {
                    int slash = path.indexOf('/', 1);
                    if (slash < 0) return "/";
                    path = path.substring(slash);
                }
                return path;
            }
            case "PREFIX_PATH" -> {
                return safePath(value) && !value.contains("{") ? value + path : null;
            }
            case "SET_PATH" -> {
                if (!safePath(value)) return null;
                var parts = segments(value);
                var result = new StringBuilder();
                for (String part : parts) {
                    var variable = VARIABLE.matcher(part);
                    if (variable.matches()) part = captures.get(variable.group(1));
                    if (part == null || result.length() + part.length() >= MAX_PATH) return null;
                    result.append('/').append(part);
                }
                return result.isEmpty() ? "/" : result.toString();
            }
            default -> { return null; }
        }
    }

    private static String target(String destination) {
        if (destination == null) return null;
        try {
            URI uri = URI.create(destination);
            if (uri.getScheme() == null || !Set.of("http", "https", "lb").contains(uri.getScheme().toLowerCase(Locale.ROOT))
                    || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                    || !Set.of("", "/").contains(uri.getRawPath())) return null;
            return uri.getHost().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
