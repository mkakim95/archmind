package kz.kazdream.archmind.analysis.java;

import java.net.URI;
import kz.kazdream.archmind.capability.http.HttpJourneyResolver;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Journey;
import kz.kazdream.archmind.indexing.application.port.out.SourceScopeClassifier.SourceRole;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.type.TypeReference;
import java.util.*;
import java.util.regex.Pattern;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Edge;
import kz.kazdream.archmind.environment.application.port.out.EnvironmentAnalyzer;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.indexing.domain.analysis.*;
import org.springframework.stereotype.Component;

/** Resolve declared configuration and HTTP dependencies. This does not imply that any HTTP request was made. */
@Component
public final class SpringEnvironmentResolver implements EnvironmentAnalyzer {
    private static final Set<String> JVM_OPTIONS = Set.of(
            "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "JAVA_OPTS", "JAVA_OPTIONS");
    private static final Pattern FILE = Pattern.compile(
            "(?:application|bootstrap)(?:-([a-zA-Z0-9_.-]+))?\\.(?:ya?ml|properties)");
    private final SpringConfigurationFileAnalyzer spring = new SpringConfigurationFileAnalyzer();

    private static final ObjectMapper JSON = new ObjectMapper();
    private final SpringGatewayAnalyzer gateway = new SpringGatewayAnalyzer();

    public String version() {
        return "spring-environment-4/" + spring.version() + "/" + JavaRestFileAnalyzer.VERSION + "/" + gateway.version();
    }

    public boolean selectsSource(Binding binding, String path) {
        if (!"spring".equals(binding.selectors().get("application"))) return false;
        String root = binding.selectors().getOrDefault("applicationRoot", "src/main/resources");
        return root.endsWith("/resources") && path.startsWith(root.substring(0, root.length() - "resources".length()) + "java/")
                && path.endsWith(".java") && new JavaSourceScopeClassifier().classify(path) == SourceRole.PRODUCTION;
    }

    public List<Journey> link(List<Fact> facts, Map<UUID, String> names) {
        return new HttpJourneyResolver(facts, names).resolve();
    }

    private int priority(Binding binding, String path) {
        String root = binding.selectors().getOrDefault("applicationRoot", "src/main/resources") + "/";
        if (!"spring".equals(binding.selectors().get("application")) || !path.startsWith(root)) return -1;
        var matcher = FILE.matcher(path.substring(root.length()));
        if (!matcher.matches()) return -1;
        if (matcher.group(1) == null) return 0;
        int index = Arrays.asList(binding.selectors().getOrDefault("profiles", "").split(",")).indexOf(matcher.group(1));
        return index < 0 ? -1 : index + 1;
    }

    public boolean selects(Binding binding, String path) { return priority(binding, path) >= 0; }

    public Result resolve(Binding binding, List<IndexingFileInput> files, List<AnalysisContribution> deployment) {
        var collector = spring.contextCollector();
        var declarations = new ArrayList<AnalysisContribution>();
        for (var d : deployment) {
            if (!d.namespace().equals("environment")) continue;
            String key = SpringConfigurationFileAnalyzer.canonicalKey(d.key());
            if (JVM_OPTIONS.contains(d.key()) || key.startsWith("spring.config.")
                    || key.startsWith("spring.profiles.") || key.equals("spring.application.json")
                    || key.startsWith("spring.cloud.gateway.") && !key.matches(
                            "spring[.]cloud[.]gateway[.](server[.]webflux[.])?routes[.][0-9]+[.]uri"))
                return new Result(List.of(), List.of("UNMODELED_OVERRIDE"));
            declarations.add(new AnalysisContribution(SpringConfigurationFileAnalyzer.ENVIRONMENT,
                    key, d.value(), d.origin()));
        }
        var chosen = new TreeMap<String, List<AnalysisContribution>>();
        var levels = new HashMap<String, Integer>();
        for (var file : files) {
            int level = priority(binding, file.path());
            if (level < 0) continue;
            var local = spring.contextCollector();
            try {
                local.add(file);
            } catch (IllegalArgumentException malformed) {
                return new Result(List.of(), List.of("INVALID_CONFIGURATION"));
            }
            for (var d : local.build().contributions(file.path())) {
                if (!d.namespace().equals(SpringConfigurationFileAnalyzer.PROPERTY)) continue;
                if (d.key().startsWith("spring.config.") || d.key().startsWith("spring.profiles."))
                    return new Result(List.of(), List.of("UNMODELED_OVERRIDE"));
                if (level > levels.getOrDefault(d.key(), -1)) {
                    levels.put(d.key(), level);
                    chosen.put(d.key(), new ArrayList<>());
                }
                if (level == levels.get(d.key())) chosen.get(d.key()).add(d);
            }
        }
        // Resolve single-level application references after explicit environment overrides.
        // A nested or cyclic reference must block its default instead of guessing a value.
        Set<String> external = new HashSet<>();
        declarations.forEach(d -> external.add(d.key()));
        Set<String> references = new HashSet<>();
        var placeholder = Pattern.compile("\\$\\{([a-zA-Z_][a-zA-Z0-9_.-]*)[:}]");
        chosen.values().forEach(values -> values.forEach(d -> {
            if (d.value() == null) return;
            var matcher = placeholder.matcher(d.value());
            while (matcher.find()) references.add(SpringConfigurationFileAnalyzer.canonicalKey(matcher.group(1)));
        }));
        for (String key : references) {
            if (external.contains(key)) continue;
            for (var d : chosen.getOrDefault(key, List.of())) {
                String literal = d.value() != null && d.value().contains("${") ? null : d.value();
                declarations.add(new AnalysisContribution(SpringConfigurationFileAnalyzer.ENVIRONMENT,
                        key, literal, d.origin()));
            }
        }
        chosen.values().forEach(declarations::addAll);
        var context = selectedContext(collector.resolve(RepositoryAnalysisContext.declarations(declarations)),
                external, declarations);
        var edges = new ArrayList<Edge>();
        var gaps = new LinkedHashSet<String>();
        for (String key : chosen.keySet()) {
            if (!key.matches("[a-z0-9_.-]{1,180}") || ConfigurationSecurity.secretKey(key)) continue;
            var property = context.input(SpringConfigurationFileAnalyzer.PROPERTY, key);
            String value = context.configurationProperties().get(key);
            var origins = property.origins();
            if (value == null) {
                gaps.add("UNRESOLVED_CONFIGURATION");
                continue;
            }
            if (!value.matches("(?i)https?://.*")) continue;
            try {
                URI uri = URI.create(value);
                if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                        || uri.getRawFragment() != null || uri.getPort() > 65535 || uri.getPort() == 0)
                    throw new IllegalArgumentException();
                String destination = uri.getScheme().toLowerCase(Locale.ROOT) + "://"
                        + uri.getRawAuthority().toLowerCase(Locale.ROOT);
                edges.add(new Edge(binding.applicationService(), key, destination, origins));
            } catch (IllegalArgumentException unsafe) {
                gaps.add("UNSAFE_DESTINATION");
            }
        }
        try {
            var facts = observations(binding, files, deployment, context);
            return new Result(edges, List.copyOf(gaps), facts);
        } catch (IllegalArgumentException unsupported) {
            gaps.add("UNSUPPORTED_SOURCE");
            return new Result(edges, List.copyOf(gaps));
        }
    }

    private RepositoryAnalysisContext selectedContext(RepositoryAnalysisContext context, Set<String> external,
                                                       List<AnalysisContribution> declarations) {
        var values = new HashMap<>(context.configurationProperties());
        var bindings = new HashMap<>(context.bindings());
        for (String key : external) {
            var override = context.input(SpringConfigurationFileAnalyzer.ENVIRONMENT, key);
            var property = context.input(SpringConfigurationFileAnalyzer.PROPERTY, key);
            var origins = new ArrayList<>(property.origins());
            origins.addAll(override.origins());
            var selected = new AnalysisInput(property.namespace(), key, override.state(), override.digest(), origins);
            bindings.put(selected.id(), selected);
            values.remove(key);
            if (override.state() == AnalysisInput.State.RESOLVED) {
                values.put(key, declarations.stream().filter(d -> d.id().equals(override.id()))
                        .findFirst().orElseThrow().value());
            }
        }
        return new RepositoryAnalysisContext(values, Map.of(), Map.of(), Map.of(), context.contributionsByPath(), bindings);
    }

    private List<Fact> observations(Binding binding, List<IndexingFileInput> files,
                                    List<AnalysisContribution> deployment, RepositoryAnalysisContext selected) {
        var rest = JavaRestFileAnalyzer.forEnvironment();
        var beans = rest.contextCollector();
        files.stream().filter(rest::supports).forEach(beans::add);
        var context = beans.resolve(selected.merge(beans.build()));
        var facts = new ArrayList<Fact>();
        UUID service = binding.applicationService();
        String name = context.configurationProperties().get("spring.application.name");
        if (name != null && name.matches("[a-zA-Z0-9._-]{1,253}")) {
            facts.add(new Fact(service, "HTTP_IDENTITY", Map.of("name", name),
                    context.input(SpringConfigurationFileAnalyzer.PROPERTY, "spring.application.name").origins()));
        }
        deployment.stream().filter(d -> d.namespace().equals("service-port")).forEach(d ->
                facts.add(new Fact(service, "HTTP_IDENTITY", Map.of("name", d.key()), List.of(d.origin()))));
        String routeFile = null;
        for (var file : files) {
            var result = rest.supports(file) ? rest.analyze(file, context) : gateway.analyze(file, context);
            for (var node : result.nodes()) {
                Map<String, Object> attrs = JSON.readValue(node.attributesJson(), new TypeReference<>() {});
                String kind = node.type().name().equals("API_ENDPOINT") ? "API_ENDPOINT" : (String) attrs.get("kind");
                if (kind == null || !Set.of("API_ENDPOINT", "HTTP_CLIENT_CALL", "HTTP_ROUTE").contains(kind)) continue;
                var evidence = node.evidence();
                var origins = new ArrayList<AnalysisInput.Origin>();
                origins.add(new AnalysisInput.Origin(file.repositoryId(), file.commitSha(), file.path(),
                        evidence.startLine(), evidence.endLine(), evidence.analyzerName(), evidence.analyzerVersion()));
                origins.addAll(evidence.origins());
                if ("HTTP_ROUTE".equals(kind)) {
                    // Spring replaces route lists as a unit. Never mix one file's predicate with
                    // a destination from the same list index in another selected profile.
                    if (routeFile != null && !routeFile.equals(file.path()))
                        throw new IllegalArgumentException("Multiple route documents");
                    routeFile = file.path();
                    String key = (String) attrs.get("destinationKey");
                    attrs.put("destination", SpringGatewayAnalyzer.destination(context.configurationProperties().get(key)));
                }
                facts.add(new Fact(service, kind, attrs, origins));
            }
        }
        return facts;
    }
}
