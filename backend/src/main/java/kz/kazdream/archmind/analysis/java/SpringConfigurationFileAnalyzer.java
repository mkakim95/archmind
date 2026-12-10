package kz.kazdream.archmind.analysis.java;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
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

/** Parses Spring and existing Kubernetes configuration without retaining secret values. */
@Component
public final class SpringConfigurationFileAnalyzer implements FileAnalyzer {

    static final String ANALYZER_NAME = "spring-configuration";
    static final String VERSION = "1.0.0";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_.-]*)(?::([^}]*))?}");
    private static final Pattern YAML_KEY = Pattern.compile("^(\\s*)([A-Za-z0-9_.-]+)\\s*:");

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
            boolean secret = ConfigurationSecurity.secretKey(property.key())
                    || ConfigurationSecurity.safeValue(property.key(), property.value()) == null;
            String safeValue = secret ? null : ConfigurationSecurity.safeValue(property.key(), property.value());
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
                    "resolvedValue", secret
                            ? null
                            : context.configurationProperties().get(property.key()));
            String stableIdentity = file.path() + ":" + property.key() + ":" + property.line();
            nodes.add(new AnalyzedNode(
                    NodeType.CODE_SYMBOL,
                    RestAnalysisSupport.boundedKey("config:", stableIdentity),
                    RestAnalysisSupport.displayName(property.key()),
                    AnalysisJson.object(attributes),
                    evidence(file, property.line(), secret ? 1.0 : 0.95, "property:" + property.key())));
        }
        return new FileAnalysisResult(nodes, List.of(), List.of());
    }

    @Override
    public RepositoryContextCollector contextCollector() {
        return new RepositoryContextCollector() {

            private final Map<String, Set<String>> rawProperties = new LinkedHashMap<>();
            private final Map<String, Set<String>> environment = new LinkedHashMap<>();

            @Override
            public boolean accepts(String path) {
                return mayBeConfiguration(path);
            }

            @Override
            public void add(IndexingFileInput file) {
                if (!supports(file)) {
                    return;
                }
                for (PropertyObservation property : parse(file)) {
                    String safe = ConfigurationSecurity.safeValue(property.key(), property.value());
                    if (safe == null) {
                        continue;
                    }
                    if ("KUBERNETES_ENV".equals(property.source())
                            || "KUBERNETES_CONFIG_MAP".equals(property.source())) {
                        SpringConfigurationFileAnalyzer.add(environment, canonicalKey(property.key()), safe);
                    } else {
                        SpringConfigurationFileAnalyzer.add(rawProperties, canonicalKey(property.key()), safe);
                    }
                }
            }

            @Override
            public RepositoryAnalysisContext build() {
                Map<String, String> unambiguousEnvironment = uniqueValues(environment);
                Map<String, Set<String>> resolvedCandidates = new LinkedHashMap<>();
                rawProperties.forEach((key, values) -> values.forEach(value -> {
                    String resolved = resolvePlaceholders(value, unambiguousEnvironment);
                    if (resolved != null) {
                        SpringConfigurationFileAnalyzer.add(resolvedCandidates, key, resolved);
                    }
                }));
                return new RepositoryAnalysisContext(uniqueValues(resolvedCandidates), Map.of(), Map.of());
            }
        };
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
        Properties properties = new Properties();
        try {
            properties.load(new StringReader(content));
        } catch (IOException exception) {
            return List.of();
        }
        List<PropertyObservation> result = new ArrayList<>();
        properties.stringPropertyNames().stream().sorted().forEach(key -> result.add(new PropertyObservation(
                canonicalKey(key),
                properties.getProperty(key),
                lineOfProperty(content, key),
                source,
                environmentReference(properties.getProperty(key)))));
        return result;
    }

    private List<PropertyObservation> parseYaml(String content, boolean kubernetes) {
        List<PropertyObservation> result = new ArrayList<>();
        try {
            Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
            for (Object document : yaml.loadAll(content)) {
                if (!(document instanceof Map<?, ?> root)) {
                    continue;
                }
                if (kubernetes) {
                    parseKubernetesDocument(root, content, result);
                } else {
                    flattenYaml(root, "", content, "SPRING_YAML", result);
                }
            }
        } catch (RuntimeException ignored) {
            return List.of();
        }
        return List.copyOf(result);
    }

    private void parseKubernetesDocument(
            Map<?, ?> root,
            String content,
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
                if (key.endsWith(".yml") || key.endsWith(".yaml")) {
                    result.addAll(parseYaml(value, false));
                } else if (key.endsWith(".properties")) {
                    result.addAll(parseProperties(value, "KUBERNETES_CONFIG_MAP"));
                } else {
                    result.add(new PropertyObservation(
                            canonicalKey(key), value, lineOfYamlKey(content, key),
                            "KUBERNETES_CONFIG_MAP", null));
                }
            });
        }
        collectKubernetesEnvironment(root, content, result);
    }

    private void collectKubernetesEnvironment(
            Object value,
            String content,
            List<PropertyObservation> result) {
        if (value instanceof Map<?, ?> map) {
            if (map.get("name") instanceof String name && map.get("value") instanceof String environmentValue) {
                result.add(new PropertyObservation(
                        canonicalKey(name), environmentValue, lineOfYamlKey(content, "name"),
                        "KUBERNETES_ENV", name));
            }
            map.values().forEach(child -> collectKubernetesEnvironment(child, content, result));
        } else if (value instanceof Collection<?> collection) {
            collection.forEach(child -> collectKubernetesEnvironment(child, content, result));
        }
    }

    private void flattenYaml(
            Map<?, ?> map,
            String prefix,
            String content,
            String source,
            List<PropertyObservation> result) {
        map.forEach((rawKey, rawValue) -> {
            String segment = string(rawKey);
            if (segment == null) {
                return;
            }
            String key = prefix.isBlank() ? segment : prefix + "." + segment;
            if (rawValue instanceof Map<?, ?> nested) {
                flattenYaml(nested, key, content, source, result);
            } else {
                String scalar = scalar(rawValue);
                if (scalar != null) {
                    result.add(new PropertyObservation(
                            canonicalKey(key), scalar, lineOfYamlKey(content, segment),
                            source, environmentReference(scalar)));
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

    private static String resolvePlaceholders(String value, Map<String, String> environment) {
        Matcher matcher = PLACEHOLDER.matcher(value);
        StringBuilder resolved = new StringBuilder();
        while (matcher.find()) {
            String replacement = environment.get(canonicalKey(matcher.group(1)));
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

    private static void add(Map<String, Set<String>> values, String key, String value) {
        values.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(value);
    }

    private static Map<String, String> uniqueValues(Map<String, Set<String>> candidates) {
        Map<String, String> result = new LinkedHashMap<>();
        candidates.forEach((key, values) -> {
            if (values.size() == 1) {
                result.put(key, values.iterator().next());
            }
        });
        return Collections.unmodifiableMap(result);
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

    private static int lineOfProperty(String content, String key) {
        String[] lines = content.split("\\R", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index].stripLeading();
            if (line.startsWith(key + "=") || line.startsWith(key + ":")) {
                return index + 1;
            }
        }
        return 1;
    }

    private static int lineOfYamlKey(String content, String key) {
        String[] lines = content.split("\\R", -1);
        for (int index = 0; index < lines.length; index++) {
            Matcher matcher = YAML_KEY.matcher(lines[index]);
            if (matcher.find() && matcher.group(2).equals(key)) {
                return index + 1;
            }
        }
        return 1;
    }

    private static AnalyzedEvidence evidence(
            IndexingFileInput file,
            int line,
            double confidence,
            String discriminator) {
        return RestAnalysisSupport.evidence(
                ANALYZER_NAME, VERSION, file.path(), line, line, confidence, discriminator);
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
            String source,
            String environmentReference) {}
}
