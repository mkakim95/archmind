package kz.kazdream.archmind.environment.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.UUID;
import kz.kazdream.archmind.environment.application.EnvironmentQuery;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.web.server.ResponseStatusException;

@EnabledIfEnvironmentVariable(named = "FACT_TEST_DB_URL", matches = ".+")
class EnvironmentQueryIT extends ProjectionFixture {
    @Test void pinnedLookupRejectsStaleScopeAndRetainsCitations() {
        prepare();
        drain();
        var links = mock(SourceLinkPort.class);
        when(links.create(any(), any(), any(), any(), any(), any())).thenReturn("https://example.test/file");
        var query = new EnvironmentQuery(refresh, store, links);
        String revision = refresh.current("stage").orElseThrow().revision();
        var reader = new org.springframework.transaction.support.TransactionTemplate(tx.getTransactionManager());
        reader.setReadOnly(true);
        reader.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reader.executeWithoutResult(status -> {
            assertThat(query.list()).hasSize(2).allMatch(option -> option.status().equals("READY"));
            assertThat(query.graph("stage", revision, service, null, 50, "", "").edges()).hasSize(1);
        });
        var page = query.graph("stage", revision, service, null, 50, "", "");
        assertThat(page.edges()).singleElement().satisfies(edge ->
                assertThat(edge.origins()).allMatch(o -> o.url().startsWith("https://")));
        assertThat(query.graph("stage", revision, UUID.randomUUID(), null, 10, "", "").coverage())
                .extracting(g -> g.reason()).containsExactly("MISSING_BINDING");
        assertThatThrownBy(() -> query.graph("prod", revision, null, null, 50, "", ""))
                .isInstanceOf(ResponseStatusException.class);
        var turn = query.ask("stage", revision, service, "DESTINATIONS", null);
        bump(service);
        assertThatThrownBy(() -> query.graph("stage", revision, service, null, 50, "", ""))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        refresh.sweep();
        drain();
        assertThat(query.turn("stage", revision, turn.turnId())).isEqualTo(turn);
        jdbc.sql("UPDATE source_repository SET status='DISABLED' WHERE id=?").param(repo).update();
        assertThatThrownBy(() -> query.turn("stage", revision, turn.turnId())).isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.sql("select count(*) from active_code_chunk").query(Integer.class).single()).isEqualTo(4);
    }
}
