package kz.kazdream.archmind.knowledge.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.EmbeddingStatus;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import org.junit.jupiter.api.Test;

class KnowledgeJdbcMapperTest {

    private static final Instant NOW = Instant.parse("2026-07-20T12:00:00Z");

    @Test
    void mapsArchitectureNodeWithoutExposingJdbcState() throws Exception {
        ResultSet row = mock(ResultSet.class);
        UUID id = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();
        when(row.getObject("id", UUID.class)).thenReturn(id);
        when(row.getObject("service_id", UUID.class)).thenReturn(serviceId);
        when(row.getString("node_type")).thenReturn("API_ENDPOINT");
        when(row.getString("stable_key")).thenReturn("GET /resources/{id}");
        when(row.getString("display_name")).thenReturn("Get resource");
        when(row.getString("attributes")).thenReturn("{\"method\":\"GET\"}");
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(row.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));

        var mapped = KnowledgeJdbcMapper.NODE.mapRow(row, 0);

        assertThat(mapped.id()).isEqualTo(id);
        assertThat(mapped.serviceId()).isEqualTo(serviceId);
        assertThat(mapped.type()).isEqualTo(NodeType.API_ENDPOINT);
        assertThat(mapped.attributesJson()).isEqualTo("{\"method\":\"GET\"}");
    }

    @Test
    void mapsArchitectureRelation() throws Exception {
        ResultSet row = mock(ResultSet.class);
        UUID id = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        when(row.getObject("id", UUID.class)).thenReturn(id);
        when(row.getObject("service_id", UUID.class)).thenReturn(serviceId);
        when(row.getObject("source_node_id", UUID.class)).thenReturn(sourceId);
        when(row.getObject("target_node_id", UUID.class)).thenReturn(targetId);
        when(row.getString("relation_type")).thenReturn("CALLS_HTTP");
        when(row.getString("stable_key")).thenReturn("caller->resource");
        when(row.getString("attributes")).thenReturn("{}");
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(row.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));

        var mapped = KnowledgeJdbcMapper.RELATION.mapRow(row, 0);

        assertThat(mapped.type()).isEqualTo(RelationType.CALLS_HTTP);
        assertThat(mapped.sourceNodeId()).isEqualTo(sourceId);
        assertThat(mapped.targetNodeId()).isEqualTo(targetId);
    }

    @Test
    void mapsCompleteEvidenceProvenance() throws Exception {
        ResultSet row = mock(ResultSet.class);
        UUID id = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        UUID repositoryId = UUID.randomUUID();
        when(row.getObject("id", UUID.class)).thenReturn(id);
        when(row.getObject("service_id", UUID.class)).thenReturn(serviceId);
        when(row.getObject("indexed_file_id", UUID.class)).thenReturn(fileId);
        when(row.getObject("repository_id", UUID.class)).thenReturn(repositoryId);
        when(row.getString("file_path")).thenReturn("src/main/java/ResourceClient.java");
        when(row.getInt("start_line")).thenReturn(42);
        when(row.getInt("end_line")).thenReturn(48);
        when(row.getString("commit_sha")).thenReturn("a".repeat(40));
        when(row.getString("analyzer_name")).thenReturn("java-rest");
        when(row.getString("analyzer_version")).thenReturn("1.0.0");
        when(row.getBigDecimal("confidence")).thenReturn(new BigDecimal("0.9500"));
        when(row.getString("fingerprint")).thenReturn("b".repeat(64));
        when(row.getTimestamp("retired_at")).thenReturn(null);
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));

        var mapped = KnowledgeJdbcMapper.EVIDENCE.mapRow(row, 0);

        assertThat(mapped.filePath()).isEqualTo("src/main/java/ResourceClient.java");
        assertThat(mapped.startLine()).isEqualTo(42);
        assertThat(mapped.endLine()).isEqualTo(48);
        assertThat(mapped.confidence()).isEqualByComparingTo("0.9500");
        assertThat(mapped.retiredAt()).isNull();
    }

    @Test
    void mapsCodeChunkAndEmbeddingLifecycle() throws Exception {
        ResultSet chunkRow = mock(ResultSet.class);
        UUID chunkId = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        when(chunkRow.getObject("id", UUID.class)).thenReturn(chunkId);
        when(chunkRow.getObject("service_id", UUID.class)).thenReturn(serviceId);
        when(chunkRow.getObject("indexed_file_id", UUID.class)).thenReturn(fileId);
        when(chunkRow.getString("stable_key")).thenReturn("ResourceClient#0");
        when(chunkRow.getInt("ordinal")).thenReturn(0);
        when(chunkRow.getInt("start_line")).thenReturn(1);
        when(chunkRow.getInt("end_line")).thenReturn(12);
        when(chunkRow.getString("content")).thenReturn("class ResourceClient {}");
        when(chunkRow.getString("searchable_text")).thenReturn("ResourceClient");
        when(chunkRow.getString("content_hash")).thenReturn("c".repeat(64));
        when(chunkRow.getString("parser_name")).thenReturn("java");
        when(chunkRow.getString("parser_version")).thenReturn("1.0.0");
        when(chunkRow.getString("chunker_version")).thenReturn("1.0.0");
        when(chunkRow.getTimestamp("retired_at")).thenReturn(null);
        when(chunkRow.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(chunkRow.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));

        var chunk = KnowledgeJdbcMapper.CHUNK.mapRow(chunkRow, 0);

        ResultSet embeddingRow = mock(ResultSet.class);
        UUID embeddingId = UUID.randomUUID();
        when(embeddingRow.getObject("id", UUID.class)).thenReturn(embeddingId);
        when(embeddingRow.getObject("chunk_id", UUID.class)).thenReturn(chunkId);
        when(embeddingRow.getString("model_identifier")).thenReturn("approved-model");
        when(embeddingRow.getString("status")).thenReturn("PENDING");
        when(embeddingRow.getString("source_content_hash")).thenReturn("c".repeat(64));
        when(embeddingRow.getInt("attempt_count")).thenReturn(0);
        when(embeddingRow.getTimestamp("requested_at")).thenReturn(Timestamp.from(NOW));
        when(embeddingRow.getTimestamp("ready_at")).thenReturn(null);
        when(embeddingRow.getTimestamp("failed_at")).thenReturn(null);
        when(embeddingRow.getTimestamp("deleted_at")).thenReturn(null);
        when(embeddingRow.getString("last_error")).thenReturn(null);
        when(embeddingRow.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(embeddingRow.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));

        var embedding = KnowledgeJdbcMapper.EMBEDDING.mapRow(embeddingRow, 0);

        assertThat(chunk.searchableText()).isEqualTo("ResourceClient");
        assertThat(embedding.chunkId()).isEqualTo(chunk.id());
        assertThat(embedding.status()).isEqualTo(EmbeddingStatus.PENDING);
    }
}
