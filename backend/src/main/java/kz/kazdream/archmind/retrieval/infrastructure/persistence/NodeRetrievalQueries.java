package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Answers questions about the architecture nodes an indexed service declares, matched lexically
 * across node type, name, key, and attributes.
 */
@Component
final class NodeRetrievalQueries {

    private static final double NODE_SCORE = 0.76;

    private static final RowMapper<NodeRow> NODE_MAPPER =
            (rs, row) -> new NodeRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject("service_id", UUID.class),
                    rs.getString("service_name"),
                    rs.getString("node_type"),
                    rs.getString("display_name"),
                    rs.getString("stable_key"));

    private final JdbcClient jdbc;
    private final RetrievalEvidenceLoader evidenceLoader;

    NodeRetrievalQueries(JdbcClient jdbc, RetrievalEvidenceLoader evidenceLoader) {
        this.jdbc = jdbc;
        this.evidenceLoader = evidenceLoader;
    }

    List<RetrievalCandidate> findNodes(String query, Set<UUID> serviceIds, int limit) {
        List<NodeRow> rows = jdbc.sql("""
                        SELECT node.id,
                               node.service_id,
                               service.display_name AS service_name,
                               node.node_type,
                               node.display_name,
                               node.stable_key
                        FROM supported_architecture_node node
                        JOIN registered_service service ON service.id = node.service_id
                        JOIN service_catalog_entry catalog ON catalog.service_id = node.service_id
                        WHERE node.service_id IN (:serviceIds)
                          AND service.status = 'ACTIVE'
                          AND catalog.last_indexing_status = 'SUCCEEDED'
                          AND to_tsvector(
                              'simple',
                              concat_ws(' ', service.display_name, node.node_type,
                                  node.display_name, node.stable_key, node.attributes::text)
                          ) @@ websearch_to_tsquery('simple', :searchQuery)
                        ORDER BY node.updated_at DESC, service.display_name, node.id
                        LIMIT :limit
                        """)
                .param("serviceIds", serviceIds)
                .param("searchQuery", RetrievalSearchQuery.of(query))
                .param("limit", limit)
                .query(NODE_MAPPER)
                .list();
        Map<UUID, List<RetrievalEvidence>> evidence = evidenceLoader.forNodes(
                rows.stream().map(NodeRow::id).toList());
        return rows.stream()
                .map(row -> candidate(row, evidence.getOrDefault(row.id(), List.of())))
                .toList();
    }

    private static RetrievalCandidate candidate(NodeRow row, List<RetrievalEvidence> evidence) {
        return new RetrievalCandidate(
                "node:" + row.id(),
                row.serviceId(),
                RetrievalResultType.STRUCTURED_FACT,
                NODE_SCORE,
                row.serviceName() + " · " + row.nodeType(),
                row.serviceName() + " defines " + row.nodeType() + " " + row.displayName(),
                evidence);
    }

    private record NodeRow(
            UUID id,
            UUID serviceId,
            String serviceName,
            String nodeType,
            String displayName,
            String stableKey) {}
}
