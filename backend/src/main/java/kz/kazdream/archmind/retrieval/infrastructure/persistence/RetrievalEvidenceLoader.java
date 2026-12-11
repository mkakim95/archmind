package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Loads provenance for retrieved owners in one batched statement per retrieval strategy. Relations,
 * nodes, and chunks link evidence through different tables but share the projection and the
 * confidence-first ordering.
 */
@Component
final class RetrievalEvidenceLoader {

    static final String EVIDENCE_COLUMNS = """
                   evidence.id,
                   evidence.repository_id,
                   repository.display_name AS repository_name,
                   repository.provider AS repository_provider,
                   repository.remote_uri AS repository_url,
                   evidence.file_path,
                   evidence.start_line,
                   evidence.end_line,
                   evidence.commit_sha,
                   evidence.analyzer_name,
                   evidence.confidence
            """;

    private static final String EVIDENCE_TEMPLATE = """
            SELECT DISTINCT %1$s AS owner_id, %4$s
            %2$s
            JOIN active_evidence evidence ON evidence.id = link.evidence_id
            JOIN source_repository repository ON repository.id = evidence.repository_id
            WHERE %3$s IN (:ownerIds)
            ORDER BY %1$s,
                     evidence.confidence DESC,
                     evidence.file_path,
                     evidence.start_line,
                     evidence.end_line
            """;

    private static final String RELATION_EVIDENCE = sql(
            "link.relation_id",
            "FROM architecture_relation_evidence link",
            "link.relation_id");

    private static final String NODE_EVIDENCE = sql(
            "link.node_id",
            "FROM architecture_node_evidence link",
            "link.node_id");

    private static final String CHUNK_EVIDENCE = sql(
            "link.chunk_id",
            """
            FROM code_chunk_evidence link
            JOIN active_code_chunk chunk ON chunk.id = link.chunk_id""",
            "chunk.id");

    static final RowMapper<RetrievalEvidence> EVIDENCE_MAPPER =
            (rs, row) -> new RetrievalEvidence(
                    rs.getObject("id", UUID.class),
                    rs.getObject("repository_id", UUID.class),
                    rs.getString("repository_name"),
                    SourceProvider.valueOf(rs.getString("repository_provider")),
                    rs.getString("repository_url"),
                    rs.getString("file_path"),
                    rs.getInt("start_line"),
                    rs.getInt("end_line"),
                    rs.getString("commit_sha"),
                    rs.getString("analyzer_name"),
                    rs.getDouble("confidence"));

    private static final RowMapper<EvidenceRow> EVIDENCE_ROW_MAPPER =
            (rs, row) -> new EvidenceRow(
                    rs.getObject("owner_id", UUID.class),
                    EVIDENCE_MAPPER.mapRow(rs, row));

    private final JdbcClient jdbc;

    RetrievalEvidenceLoader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Map<UUID, List<RetrievalEvidence>> forRelations(List<UUID> relationIds) {
        return load(RELATION_EVIDENCE, relationIds);
    }

    Map<UUID, List<RetrievalEvidence>> forNodes(List<UUID> nodeIds) {
        return load(NODE_EVIDENCE, nodeIds);
    }

    Map<UUID, List<RetrievalEvidence>> forChunks(List<UUID> chunkIds) {
        return load(CHUNK_EVIDENCE, chunkIds);
    }

    private Map<UUID, List<RetrievalEvidence>> load(String sql, List<UUID> ownerIds) {
        if (ownerIds.isEmpty()) {
            return Map.of();
        }
        List<EvidenceRow> rows = jdbc.sql(sql)
                .param("ownerIds", ownerIds)
                .query(EVIDENCE_ROW_MAPPER)
                .list();
        Map<UUID, List<RetrievalEvidence>> evidence = new HashMap<>();
        for (EvidenceRow row : rows) {
            evidence.computeIfAbsent(row.ownerId(), ignored -> new ArrayList<>())
                    .add(row.evidence());
        }
        return evidence;
    }

    private static String sql(String ownerColumn, String fromClause, String filterColumn) {
        return EVIDENCE_TEMPLATE.formatted(ownerColumn, fromClause, filterColumn, EVIDENCE_COLUMNS);
    }

    private record EvidenceRow(UUID ownerId, RetrievalEvidence evidence) {}
}
