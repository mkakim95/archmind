package kz.kazdream.archmind.chat.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.chat.ChatProperties;
import kz.kazdream.archmind.chat.domain.RefusalDiagnostics.Kind;
import kz.kazdream.archmind.chat.infrastructure.persistence.JdbcChatHistoryStore;
import kz.kazdream.archmind.chat.infrastructure.persistence.JdbcRefusalContextLookup;
import kz.kazdream.archmind.retrieval.domain.HybridRetrievalResponse;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import kz.kazdream.archmind.source.application.SourceLinkService;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.github.GitHubSourceLinkBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class ChatRefusalDiagnosticsIT {
    @Test
    void explainsTheSelectedScopeAndReplaysTheOriginalDiagnosticsAfterReindexing() throws Exception {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        var jdbc = JdbcClient.create(db);
        var lookup = new JdbcRefusalContextLookup(jdbc);
        var links = new SourceLinkService(List.of(new GitHubSourceLinkBuilder()));
        var history = new JdbcChatHistoryStore(jdbc, links, new ObjectMapper());
        var catalog = mock(CatalogLookup.class);
        var chat = new GroundedChatServiceTestBuilder(
                request -> new HybridRetrievalResponse(request.query(), true, 0, List.of()),
                catalog, history, null, links, new ChatProperties(10, 1000, 0.6))
                .withRefusalContext(lookup).build();
        String fixture = new ClassPathResource("retrieval/fact-search.sql").getContentAsString(StandardCharsets.UTF_8);
        new TransactionTemplate(new DataSourceTransactionManager(db)).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql(fixture).update();
            UUID source = register(jdbc, catalog, "source-service");
            UUID consumer = register(jdbc, catalog, "consumer-service");
            jdbc.sql("""
                    UPDATE architecture_node_evidence l SET observed_attributes = CASE WHEN l.service_id = :source
                        THEN '{"analysisStatus":"UNSUPPORTED"}'::jsonb ELSE '{"unresolvedReason":"DYNAMIC_TARGET"}'::jsonb END
                    FROM architecture_node n WHERE n.id = l.node_id AND n.node_type = 'CODE_SYMBOL'
                    """).param("source", source).update();
            assertThat(lookup.analyzerObservations(Set.of(consumer), 8)).singleElement().satisfies(item ->
                    assertThat(item.kind()).isEqualTo(Kind.DYNAMIC_TARGET));
            jdbc.sql("UPDATE service_catalog_entry SET last_indexing_status = 'NOT_INDEXED' WHERE service_id = :id")
                    .param("id", consumer).update();

            var answer = chat.ask(new ChatCommand(null, "Which endpoint receives this call?", Set.of(source, consumer)));
            var diagnostics = answer.diagnostics();
            assertThat(answer.evidence()).isEmpty();
            assertThat(diagnostics.selectedServiceCount()).isEqualTo(2);
            assertThat(diagnostics.indexingIssues()).singleElement().satisfies(issue -> {
                assertThat(issue.serviceId()).isEqualTo(consumer);
                assertThat(issue.status()).isEqualTo(IndexingStatus.NOT_INDEXED);
            });
            assertThat(diagnostics.observations()).singleElement().satisfies(item -> {
                assertThat(item.kind()).isEqualTo(Kind.UNSUPPORTED);
                assertThat(item.source().url()).endsWith("/" + "a".repeat(40) + "/src/example.sql#L4-L8");
            });

            jdbc.sql("UPDATE indexed_file SET retired_at = now(), status = 'RETIRED' WHERE service_id = :id")
                    .param("id", source).update();
            assertThat(lookup.analyzerObservations(Set.of(source), 8)).isEmpty();
            var saved = chat.history(answer.sessionId()).messages().getLast();
            assertThat(saved.evidence()).isEmpty();
            assertThat(saved.details().diagnostics()).isEqualTo(diagnostics);
            jdbc.sql("UPDATE chat_message SET answer_details = answer_details - 'diagnostics' WHERE id = :id")
                    .param("id", answer.messageId()).update();
            assertThat(chat.history(answer.sessionId()).messages().getLast().details().diagnostics()).isNull();
        });
    }

    private static UUID register(JdbcClient jdbc, CatalogLookup catalog, String name) {
        UUID id = jdbc.sql("SELECT id FROM registered_service WHERE display_name = :name")
                .param("name", name).query(UUID.class).single();
        when(catalog.findService(id)).thenReturn(Optional.of(new CatalogServiceReference(
                id, name, SourceProvider.GITHUB, "https://github.example/team/" + name, 1, "main", true)));
        return id;
    }
}
