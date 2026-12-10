package kz.kazdream.archmind.chat.infrastructure.persistence;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.chat.application.port.out.RefusalContextLookup;
import kz.kazdream.archmind.chat.domain.RefusalDiagnostics.IndexingIssue;
import kz.kazdream.archmind.chat.domain.RefusalDiagnostics.Kind;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcRefusalContextLookup implements RefusalContextLookup {
    private final JdbcClient jdbc;

    public JdbcRefusalContextLookup(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<IndexingIssue> indexingIssues(Set<UUID> serviceIds) {
        return jdbc.sql("""
                SELECT s.id, s.display_name, c.last_indexing_status
                FROM registered_service s JOIN service_catalog_entry c ON c.service_id = s.id
                WHERE s.id IN (:ids) AND s.status = 'ACTIVE' AND c.last_indexing_status <> 'SUCCEEDED'
                ORDER BY s.display_name, s.id
                """).param("ids", serviceIds).query((rs, row) -> new IndexingIssue(
                        rs.getObject("id", UUID.class), rs.getString("display_name"),
                        IndexingStatus.valueOf(rs.getString("last_indexing_status")))).list();
    }

    @Override
    public List<Candidate> analyzerObservations(Set<UUID> serviceIds, int limit) {
        return jdbc.sql("""
                SELECT n.display_name, l.observed_attributes ->> 'analysisStatus' = 'UNSUPPORTED' AS unsupported,
                       e.id, e.repository_id, r.display_name AS repository, r.provider, r.remote_uri,
                       e.file_path, e.start_line, e.end_line, e.commit_sha, e.analyzer_name, e.confidence
                FROM architecture_node_evidence l
                JOIN architecture_node n ON n.id = l.node_id
                JOIN fact_search_evidence e ON e.id = l.evidence_id
                JOIN source_repository r ON r.id = e.repository_id AND r.status = 'REGISTERED'
                JOIN registered_service s ON s.id = l.service_id AND s.status = 'ACTIVE'
                JOIN service_catalog_entry c ON c.service_id = s.id AND c.last_indexing_status = 'SUCCEEDED'
                WHERE l.service_id IN (:ids)
                  AND (l.observed_attributes ->> 'analysisStatus' = 'UNSUPPORTED'
                       OR l.observed_attributes ->> 'unresolvedReason' = 'DYNAMIC_TARGET')
                ORDER BY s.display_name, e.file_path, e.start_line, e.id, n.id
                LIMIT :limit
                """).param("ids", serviceIds).param("limit", limit).query((rs, row) -> new Candidate(
                        rs.getBoolean("unsupported") ? Kind.UNSUPPORTED : Kind.DYNAMIC_TARGET,
                        rs.getString("display_name"), new RetrievalEvidence(
                                rs.getObject("id", UUID.class), rs.getObject("repository_id", UUID.class),
                                rs.getString("repository"), SourceProvider.of(rs.getString("provider")),
                                rs.getString("remote_uri"), rs.getString("file_path"), rs.getInt("start_line"),
                                rs.getInt("end_line"), rs.getString("commit_sha"), rs.getString("analyzer_name"),
                                rs.getDouble("confidence")))).list();
    }
}
