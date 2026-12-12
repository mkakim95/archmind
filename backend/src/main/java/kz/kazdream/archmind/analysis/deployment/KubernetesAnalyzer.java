package kz.kazdream.archmind.analysis.deployment;

import java.util.*;
import kz.kazdream.archmind.analysis.java.ConfigurationSecurity;
import kz.kazdream.archmind.environment.application.port.out.DeploymentAnalyzer;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.springframework.stereotype.Component;

@Component
public final class KubernetesAnalyzer implements DeploymentAnalyzer {
    static final String VERSION = "1.0.1";

    public String capability() { return "kubernetes"; }
    public String version() { return VERSION; }
    public boolean selects(Binding binding, String path) {
        return DeploymentSelectors.parse(binding).selects(path) && yaml(path);
    }

    static boolean yaml(String path) {
        return path.endsWith(".yaml") || path.endsWith(".yml");
    }

    static void check(List<IndexingFileInput> files) {
        if (files.size() > 128 || files.stream().mapToLong(IndexingFileInput::byteSize).sum() > 4194304
                || files.stream().anyMatch(f -> f.isBinary() || f.byteSize() > 524288)) throw new IllegalArgumentException();
    }

    public Result read(Binding binding, List<IndexingFileInput> files) {
        try {
            check(files);
            var selectors = DeploymentSelectors.parse(binding);
            for (String root : selectors.roots()) {
                if (files.stream().noneMatch(f -> f.path().equals(root) || f.path().startsWith(root + "/")))
                    return Result.incomplete("MISSING_ROOT");
            }
            var docs = files.stream().filter(f -> selects(binding, f.path()))
                    .flatMap(f -> Manifest.parse(f, f.content(), capability()).stream()).toList();
            return extract(DeploymentSelectors.parse(binding), docs, Map.of());
        } catch (RuntimeException invalid) {
            return Result.incomplete("UNSUPPORTED_MANIFEST");
        }
    }

    static Result extract(DeploymentSelectors s, List<Manifest> docs, Map<String, Manifest> values) {
        var local = docs.stream().filter(d -> s.namespace().equals(
                Objects.requireNonNullElse(d.text("metadata", "namespace"), "default"))).toList();
        var matches = local.stream().filter(d -> s.workload().equals(d.text("metadata", "name"))
                && Set.of("Deployment", "StatefulSet", "DaemonSet", "Job", "Pod").contains(d.text("kind"))).toList();
        if (matches.size() != 1) return Result.incomplete("WORKLOAD_NOT_UNIQUE");
        var workload = matches.getFirst();
        var pod = "Pod".equals(workload.text("kind")) ? workload : workload.at("spec", "template");
        var containers = pod.at("spec").list("containers").stream()
                .filter(c -> s.container().equals(c.text("name"))).toList();
        if (containers.size() != 1) return Result.incomplete("CONTAINER_NOT_UNIQUE");
        var container = containers.getFirst();
        if (container.at("command") != null || container.at("args") != null) {
            return Result.incomplete("UNMODELED_OVERRIDE");
        }
        var out = new ArrayList<AnalysisContribution>();
        for (var source : container.list("envFrom")) {
            var map = config(local, source.text("configMapRef", "name"));
            if (map == null || source.at("secretRef") != null) return Result.incomplete("UNKNOWN_ENV_FROM");
            String prefix = Objects.requireNonNullElse(source.text("prefix"), "");
            map.fields().forEach((key, value) -> add(out, prefix + key, source, ConfigurationSecurity.secretKey(key) ? null : value, values));
        }
        for (var env : container.list("env")) {
            var ref = env.at("valueFrom", "configMapKeyRef");
            var data = ref == null ? null : config(local, ref.text("name"));
            var value = env.at("valueFrom") == null ? env.at("value")
                    : data == null || env.at("valueFrom").fields().size() != 1
                    || ConfigurationSecurity.secretKey(ref.text("key")) ? null : data.at(ref.text("key"));
            add(out, env.text("name"), ref == null ? env : ref, value, values);
        }
        if (s.service() != null) {
            var services = local.stream().filter(d -> "Service".equals(d.text("kind"))
                    && s.service().equals(d.text("metadata", "name"))).toList();
            if (services.size() != 1) return Result.incomplete("SERVICE_NOT_UNIQUE");
            var spec = services.getFirst().at("spec");
            var selector = spec.at("selector");
            if (selector == null || selector.fields().isEmpty() || !matches(selector, pod)
                    || local.stream().filter(d -> d != workload)
                    .map(d -> "Pod".equals(d.text("kind")) ? d : d.at("spec", "template"))
                    .filter(Objects::nonNull).anyMatch(other -> matches(selector, other))) {
                return Result.incomplete("SERVICE_SELECTOR_MISMATCH");
            }
            if (spec.list("ports").isEmpty()) return Result.incomplete("PORT_NOT_UNIQUE");
            for (var port : spec.list("ports")) {
                var targets = container.list("ports").stream().filter(p -> p.text("name") != null
                        && p.text("name").equals(port.text("targetPort"))).toList();
                long podMatches = pod.at("spec").list("containers").stream().flatMap(c -> c.list("ports").stream())
                        .filter(p -> Objects.equals(p.text("name"), port.text("targetPort"))).count();
                if (targets.size() != 1 || podMatches != 1
                        || !Objects.requireNonNullElse(port.text("protocol"), "TCP").equals(
                                Objects.requireNonNullElse(targets.getFirst().text("protocol"), "TCP"))
                        || port.text("port") == null || !port.text("port").matches("[0-9]{1,5}"))
                    return Result.incomplete("PORT_NOT_UNIQUE");
                for (var origin : List.of(selector, pod.at("metadata", "labels"), port, targets.getFirst()))
                    out.add(new AnalysisContribution("service-port", s.service(), port.text("port"), origin.origin()));
            }
        }
        return new Result(out, List.of());
    }

    private static boolean matches(Manifest selector, Manifest pod) {
        return selector.fields().entrySet().stream().allMatch(e -> e.getValue().text() != null
                && e.getValue().text().equals(pod.text("metadata", "labels", e.getKey())));
    }

    private static Manifest config(List<Manifest> docs, String name) {
        var maps = docs.stream().filter(d -> "ConfigMap".equals(d.text("kind"))
                && name != null && name.equals(d.text("metadata", "name"))).toList();
        return maps.size() == 1 ? maps.getFirst().at("data") : null;
    }

    private static void add(List<AnalysisContribution> out, String key, Manifest use, Manifest definition,
                            Map<String, Manifest> values) {
        if (key == null || !key.matches("[a-zA-Z_][a-zA-Z0-9_.-]{0,200}")) throw new IllegalArgumentException();
        if (ConfigurationSecurity.secretKey(key)) return;
        String literal = definition == null ? null : definition.text();
        var winning = literal == null ? null : values.get(literal);
        String value = ConfigurationSecurity.safeValue(key, winning == null ? literal : winning.text());
        if (value != null && (value.contains("$") || value.contains("{{") || value.length() > 2048)) value = null;
        out.add(new AnalysisContribution("environment", key, value, use.origin()));
        if (definition != null) out.add(new AnalysisContribution("environment", key, value, definition.origin()));
        if (winning != null) out.add(new AnalysisContribution("environment", key, value, winning.origin()));
    }
}
