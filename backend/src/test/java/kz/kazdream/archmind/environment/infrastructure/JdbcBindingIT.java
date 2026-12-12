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
class JdbcBindingIT extends BindingFixture {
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

}
