package kz.kazdream.archmind.analysis.java;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import kz.kazdream.archmind.analysis.java.SpringConfigurationFileAnalyzer.YamlRanges;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;

/** Translate the two supported Spring Cloud Gateway YAML layouts into generic HTTP route observations. */
@Component
public final class SpringGatewayAnalyzer implements FileAnalyzer.EvidenceBased {
    private static final Set<String> ROUTES = Set.of(
            "spring.cloud.gateway.routes", "spring.cloud.gateway.server.webflux.routes");
    private static final Map<String, String> PREDICATES = Map.of("Path", "PATH", "Method", "METHOD");
    private static final Map<String, String> FILTERS = Map.of(
            "StripPrefix", "STRIP_PREFIX", "SetPath", "SET_PATH", "PrefixPath", "PREFIX_PATH");
    private static final Pattern REFERENCE = Pattern.compile("\\$\\{([a-zA-Z_][a-zA-Z0-9_.-]*)}");

    @Override public String name() { return "spring-gateway"; }
    @Override public String version() { return "1.0.0"; }

    @Override
    public boolean supports(IndexingFileInput file) {
        String path = file.path().toLowerCase(Locale.ROOT);
        return path.substring(path.lastIndexOf('/') + 1).matches("(application|bootstrap).*\\.ya?ml")
                && file.content().contains("gateway");
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file) {
        return analyze(file, RepositoryAnalysisContext.empty());
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file, RepositoryAnalysisContext context) {
        if (!supports(file)) return FileAnalysisResult.empty();
        var nodes = new ArrayList<AnalyzedNode>();
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        var ranges = new YamlRanges(options);
        try {
            for (var doc : new Yaml(ranges).loadAll(file.content())) {
                if (!(doc instanceof Map<?, ?> root)) continue;
                var entries = new ArrayList<Declaration>();
                collect(root, "", ranges, entries);
                boolean defaults = entries.stream().anyMatch(entry -> defaultFilters(entry.key()));
                for (var entry : entries) {
                    if (!routeKey(entry.key())) continue;
                    if (!(entry.value() instanceof List<?> routes)) {
                        nodes.add(node(file, context, Map.of(), ranges, entry.line(), entry.key(), true));
                        continue;
                    }
                    for (int i = 0; i < routes.size(); i++) {
                        Map<?, ?> route = routes.get(i) instanceof Map<?, ?> map ? map : Map.of();
                        nodes.add(node(file, context, route, ranges, ranges.line(routes, i),
                                entry.key() + "." + i + ".uri", defaults));
                    }
                }
            }
        } catch (org.yaml.snakeyaml.error.YAMLException invalid) {
            throw new IllegalArgumentException("Cannot parse gateway YAML");
        }
        return new FileAnalysisResult(nodes, List.of(), List.of());
    }

    private record Declaration(String key, Object value, int line) {}

    private static void collect(Map<?, ?> parent, String prefix, YamlRanges ranges, List<Declaration> entries) {
        parent.forEach((key, value) -> {
            if (!(key instanceof String part)) return;
            String full = prefix + part;
            if (routeKey(full) || defaultFilters(full)) {
                entries.add(new Declaration(full, value, ranges.get(parent, part).start()));
            } else if (value instanceof Map<?, ?> nested && ROUTES.stream().anyMatch(k -> k.startsWith(full + "."))) {
                collect(nested, full + ".", ranges, entries);
            }
        });
    }

    static boolean routeKey(String key) { return ROUTES.contains(key); }

    static boolean defaultFilters(String key) {
        return key.startsWith("spring.cloud.gateway.") &&
                (key.endsWith(".default-filters") || key.endsWith(".defaultFilters"));
    }

    static String destination(Object raw) {
        if (!(raw instanceof String value)) return null;
        var reference = REFERENCE.matcher(value);
        if (reference.matches()) return ConfigurationSecurity.secretKey(reference.group(1)) ? null : value;
        return value.matches("(?i)(https?|lb)://[a-z0-9.-]+(:[0-9]{1,5})?/?") ? value : null;
    }

    private AnalyzedNode node(IndexingFileInput file, RepositoryAnalysisContext context, Map<?, ?> route,
                              YamlRanges ranges, int line, String destinationKey, boolean defaults) {
        int end = line;
        for (var key : route.keySet()) {
            if (key instanceof String name) end = Math.max(end, ranges.get(route, name).end());
        }
        String id = route.get("id") instanceof String value && value.matches("[a-zA-Z0-9._-]{1,150}") ? value : "";
        var attributes = new LinkedHashMap<String, Object>();
        attributes.put("kind", "HTTP_ROUTE");
        attributes.put("routeId", id);
        attributes.put("order", route.isEmpty() ? null : order(route.containsKey("order") ? route.get("order") : 0));
        attributes.put("destination", destination(route.get("uri")));
        attributes.put("destinationKey", destinationKey);
        attributes.put("destinationLine", route.containsKey("uri") ? ranges.get(route, "uri").start() : line);
        attributes.put("predicates", steps(route, "predicates", ranges, PREDICATES, line));
        var filters = steps(route, "filters", ranges, FILTERS, line);
        if (defaults) filters.add(unsupported(line));
        attributes.put("transformations", filters);
        var input = context.input(SpringConfigurationFileAnalyzer.PROPERTY, destinationKey);
        var evidence = RestAnalysisSupport.evidence(name(), version(), file.path(), line, end, 1.0,
                destinationKey + ":" + line).withInputs(List.of(input));
        return new AnalyzedNode(NodeType.CODE_SYMBOL,
                RestAnalysisSupport.boundedKey("route:", file.path() + ":" + destinationKey + ":" + line),
                id.isEmpty() ? "HTTP route" : id, AnalysisJson.object(attributes), evidence);
    }

    private static Integer order(Object value) {
        try {
            return Integer.valueOf(String.valueOf(value));
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static List<Map<String, Object>> steps(Map<?, ?> route, String key, YamlRanges ranges,
                                                   Map<String, String> operations, int line) {
        var steps = new ArrayList<Map<String, Object>>();
        if (!route.containsKey(key)) return steps;
        if (!(route.get(key) instanceof List<?> items)) {
            steps.add(unsupported(line));
            return steps;
        }
        for (int i = 0; i < items.size(); i++) {
            int start = ranges.line(items, i);
            if (items.get(i) instanceof String text && text.contains("=")) {
                var pair = text.split("=", 2);
                var operation = operations.get(pair[0]);
                if (operation != null && pair[1].matches("[a-zA-Z0-9/._{}~*, -]{1,4096}")) {
                    steps.add(Map.of("operation", operation, "argument", pair[1], "line", start));
                    continue;
                }
            }
            steps.add(unsupported(start));
        }
        return steps;
    }

    private static Map<String, Object> unsupported(int line) {
        return Map.of("operation", "UNSUPPORTED", "argument", "", "line", line);
    }
}
