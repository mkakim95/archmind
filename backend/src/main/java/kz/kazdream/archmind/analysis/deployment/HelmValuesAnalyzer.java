package kz.kazdream.archmind.analysis.deployment;

import java.util.*;
import java.util.regex.Pattern;
import kz.kazdream.archmind.environment.application.port.out.DeploymentAnalyzer;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.nodes.*;

@Component
public final class HelmValuesAnalyzer implements DeploymentAnalyzer {
    private static final Pattern LOOKUP = Pattern.compile("\\{\\{[ \\t]*\\.Values\\.([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)*)[ \\t]*}}");

    public String capability() { return "helm"; }
    public String version() { return KubernetesAnalyzer.VERSION; }
    public boolean selects(Binding binding, String path) {
        var s = DeploymentSelectors.parse(binding);
        if (!s.selects(path)) return false;
        String root = s.roots().getFirst() + "/";
        return s.values().contains(path) || path.equals(root + "Chart.yaml") || path.equals(root + "values.yaml")
                || path.startsWith(root + "templates/") || path.startsWith(root + "charts/");
    }

    public Result read(Binding binding, List<IndexingFileInput> files) {
        try {
            KubernetesAnalyzer.check(files);
            var s = DeploymentSelectors.parse(binding);
            String root = s.roots().getFirst() + "/";
            Map<String, IndexingFileInput> selected = new HashMap<>();
            for (var f : files) if (selects(binding, f.path())) selected.put(f.path(), f);
            if (!selected.containsKey(root + "Chart.yaml")) return Result.incomplete("MISSING_CHART");
            if (document(selected.get(root + "Chart.yaml")).at("dependencies") != null)
                return Result.incomplete("CHART_DEPENDENCIES");
            var layers = new ArrayList<>(List.of(root + "values.yaml"));
            layers.addAll(s.values());
            Map<String, Manifest> leaves = new HashMap<>();
            for (String path : layers) {
                if (!selected.containsKey(path)) return Result.incomplete("MISSING_VALUES");
                merge("", document(selected.get(path)), leaves);
            }
            List<Manifest> docs = new ArrayList<>();
            Map<String, Manifest> tokens = new HashMap<>();
            for (var file : files) {
                if (!selected.containsKey(file.path()) || layers.contains(file.path())
                        || file.path().equals(root + "Chart.yaml")) continue;
                if (!file.path().startsWith(root + "templates/") || !KubernetesAnalyzer.yaml(file.path()))
                    return Result.incomplete("UNSUPPORTED_CHART");
                // Never interpolate YAML. Replace a whole scalar expression with an opaque lookup key.
                var matcher = LOOKUP.matcher(file.content());
                var text = new StringBuilder();
                while (matcher.find()) {
                    var value = leaves.get(matcher.group(1));
                    if (value == null || kz.kazdream.archmind.analysis.java.ConfigurationSecurity.secretKey(matcher.group(1))) return Result.incomplete("MISSING_VALUE");
                    String token = "archmindlookup" + UUID.randomUUID();
                    tokens.put(token, value);
                    matcher.appendReplacement(text, token);
                }
                matcher.appendTail(text);
                if (text.indexOf("{{") >= 0) return Result.incomplete("UNSUPPORTED_TEMPLATE");
                var parsed = Manifest.parse(file, text.toString(), capability());
                for (var doc : parsed) validateTokens(doc, tokens, false, false);
                docs.addAll(parsed);
            }
            return KubernetesAnalyzer.extract(s, docs, tokens);
        } catch (RuntimeException invalid) {
            return Result.incomplete("UNSUPPORTED_CHART");
        }
    }

    private static void validateTokens(Manifest node, Map<String, Manifest> tokens, boolean literal, boolean data) {
        if (node.text() != null && node.text().contains("archmindlookup")
                && (!literal || !tokens.containsKey(node.text()))) throw new IllegalArgumentException();
        node.items().forEach(n -> validateTokens(n, tokens, false, false));
        node.fields().forEach((key, child) -> {
            if (key.contains("archmindlookup")) throw new IllegalArgumentException();
            boolean envLiteral = key.equals("value") && node.text("name") != null;
            boolean configData = key.equals("data") && "ConfigMap".equals(node.text("kind"));
            validateTokens(child, tokens, data || envLiteral, configData);
        });
    }

    private Manifest document(IndexingFileInput file) {
        var docs = Manifest.parse(file, file.content(), capability());
        if (docs.size() != 1) throw new IllegalArgumentException();
        return docs.getFirst();
    }

    private static void merge(String prefix, Manifest node, Map<String, Manifest> leaves) {
        if (node.node() instanceof MappingNode) {
            if (leaves.containsKey(prefix)) throw new IllegalArgumentException();
            node.fields().forEach((key, child) -> {
                if (key.contains(".")) throw new IllegalArgumentException();
                merge(prefix.isEmpty() ? key : prefix + "." + key, child, leaves);
            });
        } else if (node.text() != null && leaves.keySet().stream().noneMatch(k -> k.startsWith(prefix + "."))) {
            leaves.put(prefix, node);
        } else throw new IllegalArgumentException();
    }
}
