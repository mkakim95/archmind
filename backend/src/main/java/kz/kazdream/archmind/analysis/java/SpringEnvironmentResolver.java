package kz.kazdream.archmind.analysis.java;

import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Edge;
import kz.kazdream.archmind.environment.application.port.out.EnvironmentAnalyzer;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.indexing.domain.analysis.*;
import org.springframework.stereotype.Component;

/** Resolve configuration only. This does not imply that any HTTP request was made. */
@Component
public final class SpringEnvironmentResolver implements EnvironmentAnalyzer {
    private static final Pattern FILE = Pattern.compile(
            "(?:^|.*/)(?:application|bootstrap)(?:-([a-zA-Z0-9_.-]+))?\\.(?:ya?ml|properties)");
    private final SpringConfigurationFileAnalyzer spring = new SpringConfigurationFileAnalyzer();

    public String version() { return "spring-environment-1/" + spring.version(); }

    private int priority(Binding binding, String path) {
        var matcher = FILE.matcher(path);
        if (!matcher.matches() || path.contains("/test/") || path.startsWith("test/")) return -1;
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
            if (key.startsWith("spring.config.") || key.startsWith("spring.profiles.") || key.equals("spring.application.json"))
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
            local.add(file);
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
        chosen.values().forEach(declarations::addAll);
        var context = collector.resolve(RepositoryAnalysisContext.declarations(declarations));
        var edges = new ArrayList<Edge>();
        var gaps = new LinkedHashSet<String>();
        for (String key : chosen.keySet()) {
            if (!key.matches("[a-z0-9_.-]{1,180}") || ConfigurationSecurity.secretKey(key)) continue;
            var property = context.input(SpringConfigurationFileAnalyzer.PROPERTY, key);
            var override = context.input(SpringConfigurationFileAnalyzer.ENVIRONMENT, key);
            String value = context.configurationProperties().get(key);
            var origins = new ArrayList<>(property.origins());
            if (override.state() != AnalysisInput.State.MISSING) {
                value = override.state() == AnalysisInput.State.RESOLVED ? declarations.stream()
                        .filter(d -> d.id().equals(override.id())).findFirst().orElseThrow().value() : null;
                origins.addAll(override.origins());
            }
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
        return new Result(edges, List.copyOf(gaps));
    }
}
