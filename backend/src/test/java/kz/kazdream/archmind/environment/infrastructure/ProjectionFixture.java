package kz.kazdream.archmind.environment.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.*;
import kz.kazdream.archmind.analysis.deployment.*;
import kz.kazdream.archmind.analysis.java.*;
import kz.kazdream.archmind.environment.application.*;
import kz.kazdream.archmind.environment.infrastructure.persistence.*;
import kz.kazdream.archmind.source.domain.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

abstract class ProjectionFixture extends BindingFixture {
    final Map<String, String> urls = new HashMap<>(Map.of("stage", "one", "prod", "two"));
    Runnable duringRead = () -> {};
    JdbcEnvironmentStore store;
    EnvironmentRefresh refresh;

    void prepare() {
        addDeployment();
        var properties = new EnvironmentProperties(true, List.of(new EnvironmentProperties.Source(SourceProvider.GITHUB, 2)),
                List.of(binding("stage"), binding("prod")));
        var bindings = new JdbcBindingStore(jdbc, properties, List.of(new DeploymentSelectors.Validator()));
        store = new JdbcEnvironmentStore(jdbc, tx);
        refresh = new EnvironmentRefresh(bindings, new BindingResolver(bindings), store,
                (coordinates, sha) -> {
                    duringRead.run();
                    var files = coordinates.projectId() == 1
                            ? Map.of("src/main/resources/application.properties", "resource.url=${RESOURCE_BASE_URL:https://fallback}")
                            : Map.of("deploy/app.yaml", manifest("stage") + "---\n" + manifest("prod"));
                    return SourceRepositorySnapshot.streamed(new SourceCommit(sha, null, Instant.EPOCH),
                            List.copyOf(files.keySet()), files::get);
                }, List.of(new KubernetesAnalyzer()), List.of(new SpringEnvironmentResolver()));
        refresh.sweep();
    }

    String manifest(String key) {
        return """
                kind: Deployment
                metadata: {namespace: %s, name: resource}
                spec:
                  template:
                    spec:
                      containers:
                        - name: main
                          env:
                            - name: RESOURCE_BASE_URL
                              value: https://%s
                """.formatted(key, urls.get(key));
    }

    void bump(UUID id) {
        jdbc.sql("UPDATE service_catalog_entry SET publication_generation=publication_generation+1 WHERE service_id=?")
                .param(id).update();
    }

    void drain() {
        assertThat(refresh.runOne()).isTrue();
        assertThat(refresh.runOne()).isTrue();
        assertThat(refresh.runOne()).isFalse();
    }

}
