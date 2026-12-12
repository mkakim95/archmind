package kz.kazdream.archmind.analysis.deployment;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import kz.kazdream.archmind.environment.application.port.out.SelectorValidator;
import kz.kazdream.archmind.environment.domain.Binding;
import org.springframework.stereotype.Component;

/** Operator paths are literal, repository-relative file names or directory roots. */
public record DeploymentSelectors(List<String> roots, List<String> values, List<String> profiles,
                                  String cluster, String namespace, String workload, String container, String service) {
    private static final Set<String> KEYS = Set.of("roots", "values", "profiles", "cluster", "namespace",
            "workload", "container", "service", "application", "applicationRoot");

    @Component
    public static class Validator implements SelectorValidator {
        public boolean supports(String capability) {
            return Set.of("kubernetes", "helm").contains(capability);
        }

        public void validate(Binding binding) {
            parse(binding);
        }
    }

    public static DeploymentSelectors parse(Binding binding) {
        var s = binding.selectors();
        if (!KEYS.containsAll(s.keySet()) || !s.containsKey("roots")
                || (binding.capability().equals("kubernetes") && s.containsKey("values"))) {
            throw new IllegalArgumentException("Unexpected deployment selectors");
        }
        if (s.containsKey("application")) name(s.get("application"));
        if (s.containsKey("applicationRoot") && !safePath(s.get("applicationRoot")))
            throw new IllegalArgumentException("Invalid application configuration root");
        var result = new DeploymentSelectors(list(s.get("roots")), list(s.get("values")), list(s.get("profiles")),
                name(s.get("cluster")), name(s.get("namespace")), name(s.get("workload")), name(s.get("container")),
                s.containsKey("service") ? name(s.get("service")) : null);
        if (binding.capability().equals("helm") && (result.values.contains(result.roots.getFirst() + "/values.yaml")
                || result.values.contains(result.roots.getFirst() + "/Chart.yaml"))) {
            throw new IllegalArgumentException("Chart defaults cannot be repeated as overrides");
        }
        result.profiles.forEach(DeploymentSelectors::name);
        for (String root : result.roots) {
            if (!safePath(root) || result.roots.stream().anyMatch(other -> root.startsWith(other + "/"))) {
                throw new IllegalArgumentException("Invalid or overlapping deployment roots");
            }
        }
        if (!result.values.stream().allMatch(result::selects)) {
            throw new IllegalArgumentException("Invalid values path");
        }
        return result;
    }

    public boolean selects(String path) {
        return safePath(path) && roots.stream().anyMatch(root -> path.equals(root) || path.startsWith(root + "/"));
    }

    private static boolean safePath(String path) {
        if (path.length() > 512) return false;
        for (String part : path.split("/", -1)) {
            if (!part.matches("[a-zA-Z0-9_.-]{1,255}") || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }

    private static String name(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}")) {
            throw new IllegalArgumentException("Invalid deployment identifier");
        }
        return value;
    }

    private static List<String> list(String value) {
        if (value == null) return List.of();
        var entries = List.of(value.split(",", -1));
        if (entries.size() > 32 || new HashSet<>(entries).size() != entries.size()) {
            throw new IllegalArgumentException("Too many or duplicate deployment selections");
        }
        return entries;
    }
}
