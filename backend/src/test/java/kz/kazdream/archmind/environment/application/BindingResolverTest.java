package kz.kazdream.archmind.environment.application;

import static org.assertj.core.api.Assertions.*;

import java.util.*;
import kz.kazdream.archmind.analysis.deployment.DeploymentSelectors;
import kz.kazdream.archmind.environment.domain.*;
import kz.kazdream.archmind.environment.infrastructure.EnvironmentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BindingResolverTest {
    final UUID repo = UUID.randomUUID(), branch = UUID.randomUUID();
    final Binding binding = new Binding(UUID.randomUUID(), "stage", UUID.randomUUID(), repo,
            UUID.randomUUID(), UUID.randomUUID(), "helm", Map.of("roots", "chart,overrides",
            "cluster", "east", "namespace", "stage", "workload", "resource", "container", "main",
            "values", "chart/a.yaml,overrides/b.yaml", "profiles", "base,stage"));

    Binding change(String key, String value) {
        var selectors = new TreeMap<>(binding.selectors());
        selectors.put(key, value);
        return new Binding(binding.id(), binding.environment(), binding.applicationService(), repo,
                binding.deploymentService(), binding.deploymentRepo(), binding.capability(), selectors);
    }

    @Test void generationIsPartOfIdentityAndPartialResultsAreIncomplete() {
        var a = new InputRevision(repo, branch, "a".repeat(40), 1L);
        var b = new InputRevision(repo, branch, a.commitSha(), 2L);
        assertThat(a).isNotEqualTo(b);
        assertThatThrownBy(() -> new BindingResolver(ignored -> List.of(a)).resolve(binding))
                .isInstanceOf(BindingResolver.IncompleteInput.class);
    }

    @Test void digestPreservesOverrideOrderButIgnoresMapOrder() {
        assertThat(change("roots", "chart,overrides").digest()).isEqualTo(binding.digest());
        assertThat(change("values", "overrides/b.yaml,chart/a.yaml").digest()).isNotEqualTo(binding.digest());
        var selectors = DeploymentSelectors.parse(binding);
        assertThat(selectors.values()).containsExactly("chart/a.yaml", "overrides/b.yaml");
        assertThat(selectors.selects("charts/main.yaml")).isFalse();
        assertThat(selectors.selects("chart/templates/main.yaml")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/chart/a", "chart/../a", "chart/*", "chart/a,chart/a", "other/a", "chart//a", "chart/a,"})
    void refusesUnsafeSelections(String value) {
        assertThatIllegalArgumentException().isThrownBy(() -> DeploymentSelectors.parse(change("values", value)));
    }

    @Test void rejectsDuplicatesAndUnknownSettings() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new EnvironmentProperties(true, List.of(), List.of(binding, binding)));
        assertThatIllegalArgumentException().isThrownBy(() -> DeploymentSelectors.parse(change("profiles", "a,a")));
        assertThatIllegalArgumentException().isThrownBy(() -> DeploymentSelectors.parse(change("extra", "unknown")));
    }
}
