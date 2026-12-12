package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.*;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.indexing.domain.analysis.*;
import org.junit.jupiter.api.Test;

class SpringEnvironmentResolverTest {
    final SpringEnvironmentResolver analyzer = new SpringEnvironmentResolver();
    final Binding binding = new Binding(UUID.randomUUID(), "stage", UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), "kubernetes", Map.of("application", "spring"));

    IndexingFileInput file(String text) {
        return new IndexingFileInput(binding.applicationService(), binding.applicationRepo(), "main",
                "src/main/resources/application.properties", "a".repeat(40), text);
    }

    @Test void requiresSelectedApplicationAndSourceRoot() {
        assertThat(analyzer.selects(binding, "docs/application.yaml")).isFalse();
        var other = new Binding(binding.id(), "stage", binding.applicationService(), binding.applicationRepo(),
                binding.deploymentService(), binding.deploymentRepo(), "kubernetes", Map.of());
        assertThat(analyzer.selects(other, file("").path())).isFalse();
    }

    @Test void malformedConfigurationIsACoverageGap() {
        var result = analyzer.resolve(binding, List.of(file("a=\\uZZZZ")), List.of());
        assertThat(result.edges()).isEmpty();
        assertThat(result.diagnostics()).contains("INVALID_CONFIGURATION");
    }

    @Test void applicationPropertyNeverSilentlyFallsBack() {
        var result = analyzer.resolve(binding, List.of(file(
                "base.url=https://actual\nresource.url=${base.url:https://fallback}")), List.of());
        assertThat(result.edges()).hasSize(2).allMatch(e -> e.destination().equals("https://actual"));
        assertThat(result.edges().getLast().origins()).hasSize(2);
    }

    @Test void secretAndConflictingSourcesBlockDefaults() {
        var origin = new AnalysisInput.Origin(binding.deploymentRepo(), "b".repeat(40), "app.yaml", 3, 4, "fixture", "1");
        var secret = new AnalysisContribution("environment", "BASE_URL", null, origin);
        var source = new AnalysisContribution("environment", "BASE_URL", "https://one", origin);
        for (var declarations : List.of(List.of(secret), List.of(secret, source),
                List.of(source, new AnalysisContribution("environment", "BASE_URL", "https://two", origin)))) {
            var result = analyzer.resolve(binding, List.of(file("resource.url=${BASE_URL:https://fallback}")), declarations);
            assertThat(result.edges()).isEmpty();
            assertThat(result.diagnostics()).isNotEmpty();
        }
    }

    @Test void jvmOptionsCanOverrideApplicationProperties() {
        var origin = new AnalysisInput.Origin(binding.deploymentRepo(), "b".repeat(40), "app.yaml", 3, 4, "fixture", "1");
        for (String name : List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "JAVA_OPTS")) {
            var option = new AnalysisContribution("environment", name, "-Dresource.url=https://new", origin);
            var result = analyzer.resolve(binding, List.of(file("resource.url=https://old")), List.of(option));
            assertThat(result.edges()).isEmpty();
            assertThat(result.diagnostics()).containsExactly("UNMODELED_OVERRIDE");
        }
    }
}
