package kz.kazdream.archmind.environment.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.*;
import kz.kazdream.archmind.analysis.deployment.*;
import kz.kazdream.archmind.analysis.java.SpringEnvironmentResolver;
import kz.kazdream.archmind.environment.application.*;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.environment.infrastructure.persistence.*;
import kz.kazdream.archmind.source.domain.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "FACT_TEST_DB_URL", matches = ".+")
class HelmProjectionIT extends ProjectionFixture {
    Binding chart(String key) {
        var b = binding(key);
        var selectors = new HashMap<>(b.selectors());
        selectors.put("roots", "chart");
        selectors.put("values", "chart/" + key + ".yaml");
        selectors.put("profiles", key);
        return new Binding(b.id(), key, service, b.applicationRepo(), deployment, repo, "helm", selectors);
    }

    @Test void changingOneOverrideAtANewCommitOnlyChangesItsDeclaredDestination() {
        addDeployment();
        var properties = new EnvironmentProperties(true, List.of(new EnvironmentProperties.Source(SourceProvider.GITHUB, 2)),
                List.of(chart("stage"), chart("prod")));
        var bindings = new JdbcBindingStore(jdbc, properties, List.of(new DeploymentSelectors.Validator()));
        store = new JdbcEnvironmentStore(jdbc, tx);
        refresh = new EnvironmentRefresh(bindings, new BindingResolver(bindings), store,
                (coordinates, sha) -> {
                    var files = coordinates.projectId() == 1
                            ? Map.of("src/main/resources/application.properties", "resource.url=https://default",
                                     "src/main/resources/application-stage.properties", "resource.url=${RESOURCE_BASE_URL}",
                                     "src/main/resources/application-prod.properties", "resource.url=${RESOURCE_BASE_URL}")
                            : Map.of("chart/Chart.yaml", "name: chart", "chart/values.yaml", "base: https://default",
                                     "chart/stage.yaml", "base: https://" + (sha.startsWith("c") ? "new" : "old"),
                                     "chart/prod.yaml", "base: https://unchanged",
                                     "chart/templates/app.yaml", (manifest("stage") + "---\n" + manifest("prod"))
                                             .replaceAll("https://(one|two)", "\"{{ .Values.base }}\""));
                    return SourceRepositorySnapshot.streamed(new SourceCommit(sha, null, Instant.EPOCH),
                            List.copyOf(files.keySet()), files::get);
                }, List.of(new HelmValuesAnalyzer()), List.of(new SpringEnvironmentResolver()));
        refresh.sweep();
        drain();
        assertThat(destination("stage")).isEqualTo("https://old");
        assertThat(destination("prod")).isEqualTo("https://unchanged");
        var commit = UUID.randomUUID();
        jdbc.sql("INSERT INTO repository_commit(id,repository_id,commit_sha) VALUES (?,?,repeat('c',40))")
                .params(commit, repo).update();
        jdbc.sql("""
                INSERT INTO indexed_commit(id,service_id,repository_id,branch_id,commit_id,commit_sha,status,completed_at)
                SELECT gen_random_uuid(),service_id,repository_id,indexed_branch_id,?,repeat('c',40),'SUCCEEDED',now()
                FROM service_catalog_entry WHERE repository_id=?
                """).params(commit, repo).update();
        jdbc.sql("UPDATE service_catalog_entry SET last_indexed_commit=repeat('c',40) WHERE repository_id=?")
                .param(repo).update();
        bump(deployment);
        refresh.sweep();
        drain();
        assertThat(destination("stage")).isEqualTo("https://new");
        assertThat(destination("prod")).isEqualTo("https://unchanged");
        assertThat(refresh.current("stage").orElseThrow().edges().getFirst().origins())
                .extracting(o -> o.path()).containsExactlyInAnyOrder("src/main/resources/application-stage.properties",
                        "chart/templates/app.yaml", "chart/templates/app.yaml", "chart/stage.yaml");
    }

    String destination(String key) {
        return refresh.current(key).orElseThrow().edges().getFirst().destination();
    }
}
