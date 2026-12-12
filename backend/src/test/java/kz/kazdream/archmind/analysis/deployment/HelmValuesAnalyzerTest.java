package kz.kazdream.archmind.analysis.deployment;

import static kz.kazdream.archmind.analysis.deployment.KubernetesAnalyzerTest.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class HelmValuesAnalyzerTest {
    @Test void directOnlyWithLastOverrideAndBothOrigins() throws Exception {
        for (String expression : List.of("{{ .Values.base }}", "{{ .Values.base | quote }}", "{{ include \"base\" . }}")) {
            var result = new HelmValuesAnalyzer().read(binding("helm"), List.of(file("Chart.yaml", "name: chart"),
                    file("values.yaml", "base: https://default"), file("a.yaml", "base: https://first"),
                    file("b.yaml", "base: https://last"),
                    file("templates/app.yaml", workload().replace("https://target", expression.replace("\"", "'")))));
            if (expression.contains("Values.base }}")) {
                assertThat(result.declarations()).filteredOn(d -> d.key().equals("RESOURCE_BASE_URL"))
                        .allMatch(d -> "https://last".equals(d.value())).extracting(d -> d.origin().path())
                        .contains("chart/b.yaml", "chart/templates/app.yaml");
            } else {
                assertThat(result.diagnostics()).isNotEmpty();
                assertThat(result.declarations()).isEmpty();
            }
        }
    }
}
