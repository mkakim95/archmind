package kz.kazdream.archmind.environment.infrastructure;

import static org.assertj.core.api.Assertions.*;

import java.util.*;
import kz.kazdream.archmind.analysis.deployment.DeploymentSelectors;
import kz.kazdream.archmind.environment.application.BindingResolver;
import kz.kazdream.archmind.environment.domain.*;
import kz.kazdream.archmind.environment.infrastructure.persistence.JdbcBindingStore;
import kz.kazdream.archmind.indexing.infrastructure.persistence.IndexDatabase;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "FACT_TEST_DB_URL", matches = ".+")
class JdbcBindingIT extends IndexDatabase {
    final UUID deployment = UUID.randomUUID(), repo = UUID.randomUUID();

    Binding binding(String environment) {
        return new Binding(UUID.randomUUID(), environment, service,
                jdbc.sql("SELECT repository_id FROM service_catalog_entry WHERE service_id = ?")
                        .param(service).query(UUID.class).single(), deployment, repo, "kubernetes",
                Map.of("roots", "deploy/app.yaml", "cluster", "west", "namespace", environment,
                        "workload", "resource", "container", "main"));
    }

    @Test void onlyPublishedApprovedAndCurrentInputsAreUsable() {
        var stage = binding("stage");
        var prod = binding("prod");
        var properties = new EnvironmentProperties(true, List.of(new EnvironmentProperties.Source(SourceProvider.GITHUB, 2)),
                List.of(stage, prod));
        var store = new JdbcBindingStore(jdbc, properties, List.of(new DeploymentSelectors.Validator()));
        var resolver = new BindingResolver(store);
        store.synchronize();
        assertThatThrownBy(() -> resolver.resolve(stage)).isInstanceOf(BindingResolver.IncompleteInput.class);
        addDeployment();
        var unapproved = new JdbcBindingStore(jdbc, new EnvironmentProperties(true, List.of(), List.of(stage)),
                List.of(new DeploymentSelectors.Validator()));
        unapproved.synchronize();
        assertThatThrownBy(() -> new BindingResolver(unapproved).resolve(stage))
                .isInstanceOf(BindingResolver.IncompleteInput.class);
        store.synchronize();
        store.synchronize();
        assertThat(jdbc.sql("SELECT count(*) FROM environment_binding").query(Integer.class).single()).isEqualTo(2);
        var before = resolver.resolve(stage);
        assertThat(before).isEqualTo(resolver.resolve(prod));
        assertThat(before).extracting(InputRevision::repositoryId).containsExactly(stage.applicationRepo(), repo);
        jdbc.sql("UPDATE service_catalog_entry SET publication_generation = 2 WHERE repository_id = ?").param(repo).update();
        assertThat(resolver.resolve(stage).getLast().generation()).isEqualTo(2);
        jdbc.sql("UPDATE source_repository SET status = 'DISABLED' WHERE id = ?").param(repo).update();
        assertThatThrownBy(() -> resolver.resolve(stage)).isInstanceOf(BindingResolver.IncompleteInput.class);
        store.synchronize();
        assertThat(jdbc.sql("SELECT count(*) FROM environment_binding").query(Integer.class).single()).isZero();
    }

    void addDeployment() {
        jdbc.sql("INSERT INTO registered_service(id,stable_key,display_name) VALUES (?, 'deployment','deployment')")
                .param(deployment).update();
        jdbc.sql("""
                INSERT INTO source_repository(id,service_id,stable_key,display_name,provider,remote_uri)
                VALUES (?,?,'deployment','deployment','GITHUB','https://github.example/team/deployment')
                """).param(repo).param(deployment).update();
        var branch = UUID.randomUUID();
        var commit = UUID.randomUUID();
        jdbc.sql("INSERT INTO repository_branch(id,repository_id,name) VALUES (?,?,'main')").param(branch).param(repo).update();
        jdbc.sql("INSERT INTO repository_commit(id,repository_id,commit_sha) VALUES (?,?,repeat('b',40))")
                .param(commit).param(repo).update();
        jdbc.sql("""
                INSERT INTO indexed_commit(id,service_id,repository_id,branch_id,commit_id,commit_sha,status,completed_at)
                VALUES (gen_random_uuid(),?,?,?,?,repeat('b',40),'SUCCEEDED',now())
                """).param(deployment).param(repo).param(branch).param(commit).update();
        jdbc.sql("""
                INSERT INTO service_catalog_entry(service_id,repository_id,indexed_branch_id,provider,provider_project_id,
                    last_indexed_commit,last_indexing_status) VALUES (?,?,?,'GITHUB',2,repeat('b',40),'SUCCEEDED')
                """).param(deployment).param(repo).param(branch).update();
    }
}
