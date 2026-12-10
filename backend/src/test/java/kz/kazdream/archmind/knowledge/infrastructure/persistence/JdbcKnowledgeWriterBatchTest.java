package kz.kazdream.archmind.knowledge.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.ActiveEvidenceWrite;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.NodeEvidenceLink;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.NodeWrite;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Covers what folding these writes into single statements newly makes possible to get wrong:
 * a row that silently loses its id, and a repeated conflict key that Postgres refuses once the
 * rows share a statement. Neither shows up in the row-at-a-time shape these replace.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class JdbcKnowledgeWriterBatchTest {

    private static final Instant NOW = Instant.parse("2026-08-18T12:00:00Z");
    private static final UUID SERVICE_ID = UUID.randomUUID();
    private static final UUID FILE_ID = UUID.randomUUID();

    @Mock
    JdbcClient jdbc;

    @Mock
    NamedParameterJdbcTemplate jdbcTemplate;

    @Test
    void everyEvidenceGetsItsOwnIdBackInTheOrderItWasHandedOver() {
        JdbcKnowledgeWriter writer = new JdbcKnowledgeWriter(jdbc, jdbcTemplate);
        List<ActiveEvidenceWrite> evidences =
                List.of(evidence("alpha"), evidence("beta"), evidence("gamma"));
        Map<String, UUID> stored = respondWithOneRowPerDistinctFingerprint();

        List<UUID> ids = writer.upsertActiveEvidence(evidences);

        assertThat(ids)
                .containsExactly(stored.get("alpha"), stored.get("beta"), stored.get("gamma"))
                .doesNotContainNull();
    }

    @Test
    void aRepeatedFingerprintIsWrittenOnceAndAnsweredAtEveryPositionThatUsedIt() {
        JdbcKnowledgeWriter writer = new JdbcKnowledgeWriter(jdbc, jdbcTemplate);
        List<ActiveEvidenceWrite> evidences =
                List.of(evidence("shared"), evidence("other"), evidence("shared"));
        Map<String, UUID> stored = respondWithOneRowPerDistinctFingerprint();

        List<UUID> ids = writer.upsertActiveEvidence(evidences);

        assertThat(valueGroupsInLastStatement()).isEqualTo(2);
        assertThat(ids).containsExactly(stored.get("shared"), stored.get("other"), stored.get("shared"));
    }

    @Test
    void aRepeatedNodeAndEvidencePairIsSentOnce() {
        JdbcKnowledgeWriter writer = new JdbcKnowledgeWriter(jdbc, jdbcTemplate);
        UUID nodeId = UUID.randomUUID();
        UUID evidenceId = UUID.randomUUID();

        writer.attachNodeEvidence(
                SERVICE_ID,
                List.of(
                        new NodeEvidenceLink(nodeId, evidenceId, "{\"a\":1}"),
                        new NodeEvidenceLink(UUID.randomUUID(), evidenceId, "{\"b\":2}"),
                        new NodeEvidenceLink(nodeId, evidenceId, "{\"a\":2}")));

        ArgumentCaptor<SqlParameterSource[]> batch = ArgumentCaptor.forClass(SqlParameterSource[].class);
        verify(jdbcTemplate).batchUpdate(anyString(), batch.capture());
        assertThat(batch.getValue()).hasSize(2);
        assertThat(batch.getValue()[0].getValue("observedAttributes"))
                .as("DO UPDATE let the later row win when these were separate statements")
                .isEqualTo("{\"a\":2}");
    }

    @Test
    void anEmptyBatchNeverReachesTheDatabase() {
        JdbcKnowledgeWriter writer = new JdbcKnowledgeWriter(jdbc, jdbcTemplate);

        assertThat(writer.upsertActiveEvidence(List.of())).isEmpty();
        writer.attachNodeEvidence(SERVICE_ID, List.of());

        verify(jdbcTemplate, never()).batchUpdate(anyString(), any(SqlParameterSource[].class));
        verify(jdbcTemplate, never())
                .query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));
    }

    @Test
    void nodesSharingAStableKeyAreWrittenOnceAndShareTheirId() {
        JdbcKnowledgeWriter writer = new JdbcKnowledgeWriter(jdbc, jdbcTemplate);
        Map<List<Object>, UUID> stored = respondWithOneRowPerDistinctNodeKey();

        List<UUID> ids = writer.upsertNodes(List.of(
                node("orders-api"), node("orders-db"), node("orders-api")));

        assertThat(valueGroupsInLastStatement()).isEqualTo(2);
        assertThat(ids)
                .containsExactly(
                        stored.get(nodeKey("orders-api")),
                        stored.get(nodeKey("orders-db")),
                        stored.get(nodeKey("orders-api")))
                .doesNotContainNull();
    }

    private Map<List<Object>, UUID> respondWithOneRowPerDistinctNodeKey() {
        Map<List<Object>, UUID> stored = new HashMap<>();
        doAnswer(invocation -> {
                    SqlParameterSource parameters = invocation.getArgument(1);
                    RowCallbackHandler handler = invocation.getArgument(2);
                    for (int i = 0; i < countValueGroups(invocation.getArgument(0)); i++) {
                        String stableKey = (String) parameters.getValue("stableKey" + i);
                        UUID id = stored.computeIfAbsent(nodeKey(stableKey), key -> UUID.randomUUID());
                        handler.processRow(nodeRow(id, stableKey));
                    }
                    return null;
                })
                .when(jdbcTemplate)
                .query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));
        return stored;
    }

    private static List<Object> nodeKey(String stableKey) {
        return List.of(SERVICE_ID, NodeType.SERVICE.name(), stableKey);
    }

    private static ResultSet nodeRow(UUID id, String stableKey) throws SQLException {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getObject(eq("id"), eq(UUID.class))).thenReturn(id);
        when(resultSet.getObject(eq("service_id"), eq(UUID.class))).thenReturn(SERVICE_ID);
        when(resultSet.getString("node_type")).thenReturn(NodeType.SERVICE.name());
        when(resultSet.getString("stable_key")).thenReturn(stableKey);
        return resultSet;
    }

    private static NodeWrite node(String stableKey) {
        return new NodeWrite(
                UUID.randomUUID(), SERVICE_ID, NodeType.SERVICE, stableKey, stableKey, "{}", NOW);
    }

    /** Answers the upsert the way Postgres does: one row per distinct conflict key. */
    private Map<String, UUID> respondWithOneRowPerDistinctFingerprint() {
        Map<String, UUID> stored = new HashMap<>();
        doAnswer(invocation -> {
                    String sql = invocation.getArgument(0);
                    RowCallbackHandler handler = invocation.getArgument(2);
                    for (String fingerprint : fingerprintsIn(invocation.getArgument(1), sql)) {
                        UUID id = stored.computeIfAbsent(fingerprint, key -> UUID.randomUUID());
                        handler.processRow(row(id, fingerprint));
                    }
                    return null;
                })
                .when(jdbcTemplate)
                .query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));
        return stored;
    }

    private static List<String> fingerprintsIn(SqlParameterSource parameters, String sql) {
        List<String> fingerprints = new ArrayList<>();
        for (int i = 0; i < countValueGroups(sql); i++) {
            fingerprints.add((String) parameters.getValue("fingerprint" + i));
        }
        return fingerprints;
    }

    private int valueGroupsInLastStatement() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate)
                .query(sql.capture(), any(SqlParameterSource.class), any(RowCallbackHandler.class));
        return countValueGroups(sql.getValue());
    }

    private static int countValueGroups(String sql) {
        return sql.split("\\(:id", -1).length - 1;
    }

    private static ResultSet row(UUID id, String fingerprint) throws SQLException {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getObject(eq("id"), eq(UUID.class))).thenReturn(id);
        when(resultSet.getObject(eq("indexed_file_id"), eq(UUID.class)))
                .thenReturn(FILE_ID);
        when(resultSet.getString("fingerprint")).thenReturn(fingerprint);
        return resultSet;
    }

    private static ActiveEvidenceWrite evidence(String fingerprint) {
        return new ActiveEvidenceWrite(
                UUID.randomUUID(),
                SERVICE_ID,
                FILE_ID,
                UUID.randomUUID(),
                "src/main/java/Example.java",
                1,
                10,
                "a".repeat(40),
                "analyzer",
                "1.0.0",
                1.0,
                fingerprint,
                NOW);
    }
}
