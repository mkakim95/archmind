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

@EnabledIfEnvironmentVariable(named = "FACT_TEST_DB_URL", matches = ".+")
class JdbcEnvironmentProjectionIT extends ProjectionFixture {
    @Test void onlyPublishesCompleteCurrentInputs() {
        prepare();
        drain();
        var first = refresh.current("stage").orElseThrow();
        assertThat(first.edges()).singleElement().satisfies(edge -> {
            assertThat(edge.destination()).isEqualTo("https://one");
            assertThat(edge.origins()).extracting(o -> o.commitSha()).contains("a".repeat(40), "b".repeat(40));
        });
        var prod = refresh.current("prod").orElseThrow();
        bump(deployment);
        urls.put("stage", "three");
        assertThat(refresh.current("stage")).isEmpty();
        refresh.sweep();
        drain();
        assertThat(refresh.current("stage").orElseThrow().edges().getFirst().destination()).isEqualTo("https://three");
        assertThat(refresh.current("prod").orElseThrow().edges()).isEqualTo(prod.edges());
        bump(service);
        refresh.sweep();
        duringRead = () -> bump(service);
        assertThat(refresh.runOne()).isTrue();
        assertThat(refresh.current("stage")).isEmpty();
        assertThat(refresh.current("prod")).isEmpty();
        assertThat(jdbc.sql("select count(*) from environment_revision").query(Integer.class).single()).isEqualTo(4);
        duringRead = () -> {};
        refresh.sweep();
        drain();
        assertThat(refresh.current("stage")).isPresent();
        jdbc.sql("UPDATE source_repository SET status='DISABLED' WHERE id=?").param(repo).update();
        assertThat(refresh.current("stage")).isEmpty();
        assertThat(jdbc.sql("select count(*) from active_code_chunk").query(Integer.class).single()).isEqualTo(4);
    }

    @Test void cancellingAClaimBeforePublicationDiscardsTheCalculation() {
        prepare();
        duringRead = () -> {
            store.cancel("stage");
            store.cancel("prod");
        };
        assertThat(refresh.runOne()).isTrue();
        assertThat(refresh.runOne()).isFalse();
        assertThat(jdbc.sql("SELECT count(*) FROM environment_revision").query(Integer.class).single()).isZero();
    }

    @Test void disabledAdapterHidesAnExistingProjection() {
        prepare();
        drain();
        var disabled = new EnvironmentProperties(true,
                List.of(new EnvironmentProperties.Source(SourceProvider.GITHUB, 2)), List.of(binding("stage")));
        var bindings = new JdbcBindingStore(jdbc, disabled, List.of(new DeploymentSelectors.Validator()));
        var unavailable = new EnvironmentRefresh(bindings, new BindingResolver(bindings), store,
                (repository, sha) -> { throw new AssertionError(); }, List.of(), List.of(new SpringEnvironmentResolver()));
        assertThat(unavailable.current("stage")).isEmpty();
        assertThat(unavailable.runOne()).isFalse();
    }
}
