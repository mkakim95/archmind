package kz.kazdream.archmind.analysis.java;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.State;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

/** Parses Spring and existing Kubernetes configuration without retaining secret values. */
@Component
public final class SpringConfigurationFileAnalyzer implements FileAnalyzer.EvidenceBased {

    static final String PROPERTY = "spring-property";
    static final String ENVIRONMENT = "spring-environment";
    static final String ANALYZER_NAME = "spring-configuration";
    static final String VERSION = "1.1.0";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_.-]*)(?::([^}]*))?}");

    @Override
    public String name() {
        return ANALYZER_NAME;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public boolean supports(IndexingFileInput file) {
        String path = file.path().toLowerCase(Locale.ROOT);
        String name = path.substring(path.lastIndexOf('/') + 1);
        boolean springFile = (name.startsWith("application") || name.startsWith("bootstrap"))
                && (name.endsWith(".yml") || name.endsWith(".yaml") || name.endsWith(".properties"));
        return springFile || isExistingKubernetesYaml(path, file.content());
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file) {
        return analyze(file, RepositoryAnalysisContext.empty());
    }

    @Override
    public FileAnalysisResult analyze(
            IndexingFileInput file,
            RepositoryAnalysisContext context) {
        List<AnalyzedNode> nodes = new ArrayList<>();
        for (PropertyObservation property : parse(file)) {
            String safeValue = safeTemplate(property);
            boolean secret = safeValue == null;
            String namespace = namespace(property);
            Matcher placeholder = PLACEHOLDER.matcher(property.value() == null ? "" : property.value().strip());
            String environment = placeholder.matches() ? placeholder.group(1) : property.environmentReference();
            Map<String, Object> attributes = linkedAttributes(
                    "kind", "CONFIGURATION_PROPERTY",
                    "key", property.key(),
                    "source", property.source(),
                    "secret", secret,
                    "valueStatus", secret ? "REDACTED" : valueStatus(property.value()),
                    "environmentVariable", environment,
                    "value", literalForPersistence(property.value(), safeValue),
                    "resolvedValue", secret || !PROPERTY.equals(namespace)
                            ? null
                            : context.configurationProperties().get(property.key()));
            String stableIdentity = file.path() + ":" + property.key() + ":" + property.line();
            nodes.add(new AnalyzedNode(
                    NodeType.CODE_SYMBOL,
                    RestAnalysisSupport.boundedKey("config:", stableIdentity),
                    RestAnalysisSupport.displayName(property.key()),
                    AnalysisJson.object(attributes),
                    evidence(file, property.line(), property.endLine(), secret ? 1.0 : 0.95, "property:" + property.key())
                            .withInputs(propertyInputs(property, context))));
        }
        return new FileAnalysisResult(nodes, List.of(), List.of());
    }

    @Override
    public RepositoryContextCollector contextCollector() {
        return new RepositoryContextCollector() {

            private final List<AnalysisContribution> declarations = new ArrayList<>();

            @Override
            public boolean supportsIncremental() {
                return true;
            }

            @Override
            public boolean accepts(String path) {
                return mayBeConfiguration(path);
            }

            @Override
            public void add(IndexingFileInput file) {
                if (!supports(file)) {
                    return;
                }
                for (var property : parse(file)) {
                    var origin = new Origin(file.repositoryId(), file.commitSha(), file.path(), property.line(),
                            property.endLine(), ANALYZER_NAME, VERSION);
                    declarations.add(new AnalysisContribution(namespace(property), property.key(),
                            safeTemplate(property), origin));
                }
            }

            @Override
            public RepositoryAnalysisContext build() {
                return RepositoryAnalysisContext.declarations(declarations);
            }

            @Override
            public RepositoryAnalysisContext resolve(RepositoryAnalysisContext context) {
                Map<AnalysisInput.Key, AnalysisInput> bindings = new LinkedHashMap<>(context.bindings());
                var environment = ContextDeclarations.unique(context, ENVIRONMENT, bindings);
                Map<String, String> properties = new LinkedHashMap<>();
                ContextDeclarations.grouped(context, PROPERTY).forEach((key, candidates) -> {
                    var dependencies = new ArrayList<AnalysisInput>();
                    var resolved = candidates.stream().map(value -> new AnalysisContribution(PROPERTY, key,
                            resolvePlaceholders(value.value(), environment, bindings, dependencies), value.origin()))
                            .toList();
                    var input = ContextDeclarations.input(PROPERTY, key, resolved, dependencies);
                    bindings.put(input.id(), input);
                    if (input.state() == State.RESOLVED) {
                        properties.put(key, resolved.getFirst().value());
                    }
                });
                DatabaseTableFacts.collectBindings(properties, bindings);
                return new RepositoryAnalysisContext(properties, context.configurationPropertyPrefixes(),
                        context.entityTables(), context.snapshotNodesByFile(), context.contributionsByPath(), bindings);
            }
        };
    }

    private static List<AnalysisInput> propertyInputs(PropertyObservation property, RepositoryAnalysisContext context) {
        String namespace = namespace(property);
        var inputs = new ArrayList<AnalysisInput>();
        inputs.add(context.input(namespace, property.key()));
        if (PROPERTY.equals(namespace) && property.value() != null) {
            var matcher = PLACEHOLDER.matcher(property.value());
            while (matcher.find()) {
                inputs.add(context.input(ENVIRONMENT, canonicalKey(matcher.group(1))));
            }
        }
        return inputs;
    }

    private static String namespace(PropertyObservation property) {
        return property.source().startsWith("KUBERNETES_") ? ENVIRONMENT : PROPERTY;
    }

    /** Never persist raw placeholder defaults, including credentials embedded in URLs. */
    private static String safeTemplate(PropertyObservation property) {
        String value = property.value();
        if (value == null || ConfigurationSecurity.secretKey(property.key())) {
            return null;
        }
        var matcher = PLACEHOLDER.matcher(value);
        var safe = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            if (ConfigurationSecurity.secretKey(name)) {
                return null;
            }
            String replacement = "${" + name;
            if (matcher.group(2) != null) {
                String fallback = ConfigurationSecurity.safeValue(name, matcher.group(2));
                if (fallback == null) {
                    return null;
                }
                replacement += ":" + fallback;
            }
            matcher.appendReplacement(safe, Matcher.quoteReplacement(replacement + "}"));
        }
        matcher.appendTail(safe);
        return ConfigurationSecurity.safeValue(property.key(), safe.toString());
    }

    /**
     * Path-only superset of {@link #supports(IndexingFileInput)}: a Kubernetes manifest is only
     * recognized by its body, so every YAML file has to be offered to the collector.
     */
    private static boolean mayBeConfiguration(String path) {
        String normalized = path.toLowerCase(Locale.ROOT);
        String name = normalized.substring(normalized.lastIndexOf('/') + 1);
        boolean springFile = (name.startsWith("application") || name.startsWith("bootstrap"))
                && (name.endsWith(".yml") || name.endsWith(".yaml") || name.endsWith(".properties"));
        return springFile || normalized.endsWith(".yml") || normalized.endsWith(".yaml");
    }

    private List<PropertyObservation> parse(IndexingFileInput file) {
        String path = file.path().toLowerCase(Locale.ROOT);
        if (path.endsWith(".properties")) {
            return parseProperties(file.content(), "SPRING_PROPERTIES");
        }
        return parseYaml(file.content(), isExistingKubernetesYaml(path, file.content()));
    }

    private List<PropertyObservation> parseProperties(String content, String source) {
        // Let Properties handle escaping and continuations while preserving the range of each declaration.
        var result = new ArrayList<PropertyObservation>();
        String[] lines = content.split("\\r\\n?|\\n", -1);
        for (int end = 0; end < lines.length; end++) {
            String line = lines[end].stripLeading();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) {
                continue;
            }
            int start = end;
            StringBuilder entry = new StringBuilder(lines[end]);
            while (end + 1 < lines.length && continued(lines[end])) {
                entry.append('\n').append(lines[++end]);
            }
            var properties = new Properties();
            try {
                properties.load(new StringReader(entry.toString()));
            } catch (IOException | IllegalArgumentException exception) {
                throw new IllegalArgumentException("Cannot parse properties configuration");
            }
            for (String key : properties.stringPropertyNames()) {
                String value = properties.getProperty(key);
                result.add(new PropertyObservation(canonicalKey(key), value, start + 1, end + 1, source,
                        environmentReference(value)));
            }
        }
        return result;
    }

    private static boolean continued(String line) {
        int index = line.length();
        while (index > 0 && line.charAt(index - 1) == '\\') {
            index--;
        }
        return (line.length() - index) % 2 != 0;
    }

    private List<PropertyObservation> parseYaml(String content, boolean kubernetes) {
        List<PropertyObservation> result = new ArrayList<>();
        try {
            var options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            var ranges = new YamlRanges(options);
            Yaml yaml = new Yaml(ranges);
            for (Object document : yaml.loadAll(content)) {
                if (!(document instanceof Map<?, ?> root)) {
                    continue;
                }
                if (kubernetes) {
                    parseKubernetesDocument(root, ranges, result);
                } else {
                    flattenYaml(root, "", ranges, "SPRING_YAML", result);
                }
            }
        } catch (RuntimeException ignored) {
            throw new IllegalArgumentException("Cannot parse YAML configuration");
        }
        return List.copyOf(result);
    }

    private void parseKubernetesDocument(
            Map<?, ?> root,
            YamlRanges ranges,
            List<PropertyObservation> result) {
        String kind = string(root.get("kind"));
        if (kind == null || "Secret".equalsIgnoreCase(kind)) {
            return;
        }
        if ("ConfigMap".equalsIgnoreCase(kind) && root.get("data") instanceof Map<?, ?> data) {
            data.forEach((rawKey, rawValue) -> {
                String key = string(rawKey);
                String value = string(rawValue);
                if (key == null || value == null) {
                    return;
                }
                var range = ranges.get(data, key);
                if (key.endsWith(".yml") || key.endsWith(".yaml") || key.endsWith(".properties")) {
                    var nested = key.endsWith(".properties") ? parseProperties(value, "KUBERNETES_CONFIG_MAP")
                            : parseYaml(value, false);
                    nested.forEach(item -> result.add(new PropertyObservation(item.key(), item.value(),
                            Math.min(range.end(), range.start() + item.line()),
                            Math.min(range.end(), range.start() + item.endLine()), item.source(),
                            item.environmentReference())));
                } else {
                    result.add(new PropertyObservation(canonicalKey(key), value, range.start(),
                            range.end(), "KUBERNETES_CONFIG_MAP", null));
                }
            });
        }
        collectKubernetesEnvironment(root, ranges, result);
    }

    private void collectKubernetesEnvironment(
            Object value,
            YamlRanges ranges,
            List<PropertyObservation> result) {
        if (value instanceof Map<?, ?> map) {
            if (map.get("name") instanceof String name && map.get("value") instanceof String environmentValue) {
                var key = ranges.get(map, "name");
                var literal = ranges.get(map, "value");
                result.add(new PropertyObservation(canonicalKey(name), environmentValue,
                        Math.min(key.start(), literal.start()), Math.max(key.end(), literal.end()),
                        "KUBERNETES_ENV", name));
            }
            map.values().forEach(child -> collectKubernetesEnvironment(child, ranges, result));
        } else if (value instanceof Collection<?> collection) {
            collection.forEach(child -> collectKubernetesEnvironment(child, ranges, result));
        }
    }

    private void flattenYaml(
            Map<?, ?> map,
            String prefix,
            YamlRanges ranges,
            String source,
            List<PropertyObservation> result) {
        map.forEach((rawKey, rawValue) -> {
            String segment = string(rawKey);
            if (segment == null) {
                return;
            }
            String key = prefix.isBlank() ? segment : prefix + "." + segment;
            if (SpringGatewayAnalyzer.defaultFilters(key)) return;
            if (SpringGatewayAnalyzer.routeKey(key)) {
                // Only destinations are bindable. Never flatten arbitrary filter arguments into a value.
                if (rawValue instanceof List<?> routes) {
                    for (int i = 0; i < routes.size(); i++) {
                        if (routes.get(i) instanceof Map<?, ?> route && route.containsKey("uri")) {
                            var range = ranges.get(route, "uri");
                            var value = SpringGatewayAnalyzer.destination(route.get("uri"));
                            result.add(new PropertyObservation(key + "." + i + ".uri", value,
                                    range.start(), range.end(), source, environmentReference(value)));
                        }
                    }
                }
            } else if (rawValue instanceof Map<?, ?> nested) {
                flattenYaml(nested, key, ranges, source, result);
            } else {
                String scalar = scalar(rawValue);
                if (scalar != null) {
                    var range = ranges.get(map, segment);
                    result.add(new PropertyObservation(canonicalKey(key), scalar, range.start(),
                            range.end(), source, environmentReference(scalar)));
                }
            }
        });
    }

    private static String scalar(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(SpringConfigurationFileAnalyzer::string)
                    .filter(java.util.Objects::nonNull)
                    .reduce((left, right) -> left + "," + right)
                    .orElse("");
        }
        return value instanceof Map<?, ?> ? null : String.valueOf(value);
    }

    private static String literalForPersistence(String original, String safe) {
        if (safe == null || original == null || PLACEHOLDER.matcher(original.strip()).find()) {
            return null;
        }
        return safe;
    }

    private static String valueStatus(String value) {
        if (value == null) {
            return "EMPTY";
        }
        return PLACEHOLDER.matcher(value).find() ? "ENVIRONMENT_REFERENCE" : "LITERAL";
    }

    private static String resolvePlaceholders(String value, Map<String, String> environment,
                                              Map<AnalysisInput.Key, AnalysisInput> bindings,
                                              List<AnalysisInput> dependencies) {
        if (value == null) {
            return null;
        }
        Matcher matcher = PLACEHOLDER.matcher(value);
        StringBuilder resolved = new StringBuilder();
        while (matcher.find()) {
            String name = canonicalKey(matcher.group(1));
            var input = bindings.get(new AnalysisInput.Key(ENVIRONMENT, name));
            dependencies.add(input == null ? AnalysisInput.missing(ENVIRONMENT, name) : input);
            if (input != null && input.state() != State.RESOLVED) {
                return null;
            }
            String replacement = environment.get(name);
            if (replacement == null) {
                replacement = matcher.group(2);
            }
            String safeReplacement = replacement == null
                    ? null
                    : ConfigurationSecurity.safeValue(matcher.group(1), replacement);
            if (safeReplacement == null) {
                return null;
            }
            matcher.appendReplacement(resolved, Matcher.quoteReplacement(safeReplacement));
        }
        matcher.appendTail(resolved);
        return resolved.toString();
    }

    private static String environmentReference(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = PLACEHOLDER.matcher(value.strip());
        return matcher.matches() ? matcher.group(1) : null;
    }

    static String canonicalKey(String key) {
        return key.strip()
                .replaceAll("([a-z0-9])([A-Z])", "$1-$2")
                .replace('_', '.')
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\.+", ".");
    }

    private static boolean isExistingKubernetesYaml(String path, String content) {
        if (!(path.endsWith(".yml") || path.endsWith(".yaml"))) {
            return false;
        }
        String normalized = path.toLowerCase(Locale.ROOT);
        boolean location = normalized.contains("/k8s/")
                || normalized.contains("/kubernetes/")
                || normalized.contains("/helm/")
                || normalized.contains("/charts/")
                || normalized.contains("/deploy/");
        return location && content.lines().anyMatch(line -> line.stripLeading().startsWith("kind:"));
    }

    record Range(int start, int end) {}

    /** Match each key to its own YAML mapping. The same leaf name may occur in several branches. */
    static final class YamlRanges extends SafeConstructor {
        private final Map<Map<?, ?>, Map<String, Range>> ranges = new IdentityHashMap<>();

        private final Map<List<?>, List<Integer>> lines = new IdentityHashMap<>();

        @Override
        protected void constructSequenceStep2(SequenceNode node, Collection<Object> collection) {
            super.constructSequenceStep2(node, collection);
            if (collection instanceof List<?> items) {
                lines.put(items, node.getValue().stream().map(child -> child.getStartMark().getLine() + 1).toList());
            }
        }

        int line(List<?> items, int index) {
            return lines.get(items).get(index);
        }

        YamlRanges(LoaderOptions options) {
            super(options);
        }

        @Override
        protected void constructMapping2ndStep(MappingNode node, Map<Object, Object> mapping) {
            super.constructMapping2ndStep(node, mapping);
            var entries = new LinkedHashMap<String, Range>();
            for (var tuple : node.getValue()) {
                String key = string(constructObject(tuple.getKeyNode()));
                int start = tuple.getKeyNode().getStartMark().getLine() + 1;
                var end = tuple.getValueNode().getEndMark();
                entries.put(key, new Range(start, Math.max(start, end.getLine() + (end.getColumn() > 0 ? 1 : 0))));
            }
            ranges.put(mapping, entries);
        }

        Range get(Map<?, ?> map, String key) {
            return ranges.get(map).get(key);
        }
    }

    private static AnalyzedEvidence evidence(
            IndexingFileInput file,
            int line,
            int endLine,
            double confidence,
            String discriminator) {
        return RestAnalysisSupport.evidence(
                ANALYZER_NAME, VERSION, file.path(), line, endLine, confidence, discriminator);
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Map<String, Object> linkedAttributes(Object... entries) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            attributes.put((String) entries[index], entries[index + 1]);
        }
        return attributes;
    }

    private record PropertyObservation(
            String key,
            String value,
            int line,
            int endLine,
            String source,
            String environmentReference) {}
}
