package kz.kazdream.archmind.analysis.deployment;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.junit.jupiter.api.Test;

class KubernetesAnalyzerTest {
    static final UUID SERVICE = UUID.randomUUID(), REPO = UUID.randomUUID();

    static Binding binding(String capability) {
        var selectors = new HashMap<>(Map.of("roots", "chart", "cluster", "local", "namespace", "test",
                "workload", "app", "container", "main"));
        if (capability.equals("helm")) selectors.put("values", "chart/a.yaml,chart/b.yaml");
        return new Binding(UUID.randomUUID(), "test", UUID.randomUUID(), UUID.randomUUID(), SERVICE,
                REPO, capability, selectors);
    }

    static IndexingFileInput file(String path, String content) {
        return new IndexingFileInput(SERVICE, REPO, "main", "chart/" + path, "a".repeat(40), content);
    }

    static String workload() throws Exception {
        return Files.readString(Path.of("backend/src/test/resources/analysis/deployment/workload.yaml"));
    }

    @Test void joinsOnlySelectedContainerAndNamespace() throws Exception {
        var result = new KubernetesAnalyzer().read(binding("kubernetes"), List.of(file("app.yaml", workload())));
        assertThat(result.declarations()).extracting(d -> d.key())
                .contains("RESOURCE_BASE_URL", "OTHER_URL", "BLOCKED_URL").doesNotContain("API_TOKEN");
        assertThat(result.declarations()).filteredOn(d -> d.key().equals("RESOURCE_BASE_URL"))
                .allMatch(d -> "https://target".equals(d.value())).extracting(d -> d.origin().startLine())
                .contains(9, 27);
        assertThat(result.declarations()).filteredOn(d -> d.key().equals("BLOCKED_URL")).allMatch(d -> d.value() == null);
        assertThat(result.toString()).doesNotContain("synthetic-private-value", "target", "wrong");
    }

    @Test void incompleteOrDuplicateMapsCannotConfirmValues() throws Exception {
        for (String content : List.of(workload().replace("name: config, namespace: test", "name: absent, namespace: test"),
                workload() + "---\nkind: ConfigMap\nmetadata: {name: config, namespace: test}\ndata: {URL: wrong}\n",
                workload() + "---\nitems: &x [1]\nother: *x\n")) {
            var result = new KubernetesAnalyzer().read(binding("kubernetes"), List.of(file("app.yaml", content)));
            assertThat(result.diagnostics()).isNotEmpty();
            assertThat(result.declarations()).noneMatch(d -> d.value() != null);
        }
    }
}
