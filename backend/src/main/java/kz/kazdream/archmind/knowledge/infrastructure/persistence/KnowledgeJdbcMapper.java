package kz.kazdream.archmind.knowledge.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.ArchitectureRelation;
import kz.kazdream.archmind.knowledge.domain.CodeChunk;
import kz.kazdream.archmind.knowledge.domain.EmbeddingLifecycle;
import kz.kazdream.archmind.knowledge.domain.EmbeddingStatus;
import kz.kazdream.archmind.knowledge.domain.Evidence;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import org.springframework.jdbc.core.RowMapper;

final class KnowledgeJdbcMapper {

    static final RowMapper<ArchitectureNode> NODE = (rs, rowNum) -> new ArchitectureNode(
            rs.getObject("id", java.util.UUID.class),
            rs.getObject("service_id", java.util.UUID.class),
            NodeType.valueOf(rs.getString("node_type")),
            rs.getString("stable_key"),
            rs.getString("display_name"),
            rs.getString("attributes"),
            instant(rs, "created_at"),
            instant(rs, "updated_at"));

    static final RowMapper<ArchitectureRelation> RELATION = (rs, rowNum) -> new ArchitectureRelation(
            rs.getObject("id", java.util.UUID.class),
            rs.getObject("service_id", java.util.UUID.class),
            rs.getObject("source_node_id", java.util.UUID.class),
            rs.getObject("target_node_id", java.util.UUID.class),
            RelationType.valueOf(rs.getString("relation_type")),
            rs.getString("stable_key"),
            rs.getString("attributes"),
            instant(rs, "created_at"),
            instant(rs, "updated_at"));

    static final RowMapper<Evidence> EVIDENCE = (rs, rowNum) -> new Evidence(
            rs.getObject("id", java.util.UUID.class),
            rs.getObject("service_id", java.util.UUID.class),
            rs.getObject("indexed_file_id", java.util.UUID.class),
            rs.getObject("repository_id", java.util.UUID.class),
            rs.getString("file_path"),
            rs.getInt("start_line"),
            rs.getInt("end_line"),
            rs.getString("commit_sha"),
            rs.getString("analyzer_name"),
            rs.getString("analyzer_version"),
            rs.getBigDecimal("confidence"),
            rs.getString("fingerprint"),
            nullableInstant(rs, "retired_at"),
            instant(rs, "created_at"));

    static final RowMapper<CodeChunk> CHUNK = (rs, rowNum) -> new CodeChunk(
            rs.getObject("id", java.util.UUID.class),
            rs.getObject("service_id", java.util.UUID.class),
            rs.getObject("indexed_file_id", java.util.UUID.class),
            rs.getString("stable_key"),
            rs.getInt("ordinal"),
            rs.getInt("start_line"),
            rs.getInt("end_line"),
            rs.getString("content"),
            rs.getString("searchable_text"),
            rs.getString("content_hash"),
            rs.getString("parser_name"),
            rs.getString("parser_version"),
            rs.getString("chunker_version"),
            nullableInstant(rs, "retired_at"),
            instant(rs, "created_at"),
            instant(rs, "updated_at"));

    static final RowMapper<EmbeddingLifecycle> EMBEDDING = (rs, rowNum) -> new EmbeddingLifecycle(
            rs.getObject("id", java.util.UUID.class),
            rs.getObject("chunk_id", java.util.UUID.class),
            rs.getString("model_identifier"),
            EmbeddingStatus.valueOf(rs.getString("status")),
            rs.getString("source_content_hash"),
            rs.getInt("attempt_count"),
            instant(rs, "requested_at"),
            nullableInstant(rs, "ready_at"),
            nullableInstant(rs, "failed_at"),
            nullableInstant(rs, "deleted_at"),
            rs.getString("last_error"),
            instant(rs, "created_at"),
            instant(rs, "updated_at"));

    private KnowledgeJdbcMapper() {}

    private static java.time.Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getTimestamp(column).toInstant();
    }

    private static java.time.Instant nullableInstant(ResultSet rs, String column)
            throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
