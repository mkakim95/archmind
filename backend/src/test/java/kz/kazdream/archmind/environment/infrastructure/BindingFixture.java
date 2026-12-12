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

abstract class BindingFixture extends IndexDatabase {
    final UUID deployment = UUID.randomUUID(), repo = UUID.randomUUID();

    Binding binding(String environment) {
        return new Binding(UUID.randomUUID(), environment, service,
                jdbc.sql("SELECT repository_id FROM service_catalog_entry WHERE service_id = ?")
                        .param(service).query(UUID.class).single(), deployment, repo, "kubernetes",
                Map.of("application", "spring", "roots", "deploy/app.yaml", "cluster", "west", "namespace", environment,
                        "workload", "resource", "container", "main"));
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
                    last_indexed_commit,last_indexing_status,deployment_only) VALUES (?,?,?,'GITHUB',2,repeat('b',40),'SUCCEEDED',true)
                """).param(deployment).param(repo).param(branch).update();
    }
}
