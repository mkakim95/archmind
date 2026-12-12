package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import kz.kazdream.archmind.environment.infrastructure.EnvironmentProperties;
import kz.kazdream.archmind.indexing.infrastructure.persistence.IndexDatabase;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.Test;

class JdbcDeploymentEnrollmentIT extends IndexDatabase {
    @Test
    void assignsRoleBeforeAnInitialJobExistsUsingBothProviderAndProject() {
        var properties = new EnvironmentProperties(false,
                List.of(new EnvironmentProperties.Source(SourceProvider.GITLAB, 1)), List.of());
        var writer = new CatalogSourceWriter(jdbc, properties);
        var source = CatalogServiceConfiguration.register("deployment-source", "GITLAB",
                "https://gitlab.example/team/source", 1, "main", null, true, Instant.now());
        tx.executeWithoutResult(status -> writer.create(source));
        assertThat(jdbc.sql("SELECT service_id FROM service_catalog_entry WHERE deployment_only")
                .query(java.util.UUID.class).list()).containsExactly(source.id());
        assertThat(jdbc.sql("SELECT count(*) FROM indexing_job").query(Integer.class).single()).isZero();
    }
}
