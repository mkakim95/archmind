package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.application.StructuredFactIntent;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import kz.kazdream.archmind.retrieval.domain.RetrievedRelation;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Answers relation questions over the architecture graph, either as an exact structured lookup for
 * a recognized fact intent or as a lexical match across relation attributes.
 */
@Component
final class RelationRetrievalQueries {

    private static final double EXACT_FACT_SCORE = 1;
    private static final double GRAPH_RELATION_SCORE = 0.82;

    private static final String SELECT_RELATION = """
            SELECT relation.id,
                   relation.service_id,
                   service.display_name AS service_name,
                   relation.relation_type,
                   source.display_name AS source_name,
                   target.display_name AS target_name,
                   target.stable_key AS target_key
            FROM supported_architecture_relation relation
            JOIN supported_architecture_node source ON source.id = relation.source_node_id
            JOIN supported_architecture_node target ON target.id = relation.target_node_id
            JOIN registered_service service ON service.id = relation.service_id
            JOIN service_catalog_entry catalog ON catalog.service_id = relation.service_id
            WHERE relation.service_id IN (:serviceIds)
              AND service.status = 'ACTIVE'
              AND catalog.last_indexing_status = 'SUCCEEDED'
            """;

    private static final RowMapper<RelationRow> RELATION_MAPPER =
            (rs, row) -> new RelationRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject("service_id", UUID.class),
                    rs.getString("service_name"),
                    rs.getString("relation_type"),
                    rs.getString("source_name"),
                    rs.getString("target_name"),
                    rs.getString("target_key"));

    private final JdbcClient jdbc;
    private final RetrievalEvidenceLoader evidenceLoader;

    RelationRetrievalQueries(JdbcClient jdbc, RetrievalEvidenceLoader evidenceLoader) {
        this.jdbc = jdbc;
        this.evidenceLoader = evidenceLoader;
    }

    List<RetrievalCandidate> findExactFacts(
            StructuredFactIntent intent, Set<UUID> serviceIds, int limit) {
        String relationType = switch (intent.kind()) {
            case KAFKA_CONSUMER -> "CONSUMES_EVENT";
            case KAFKA_PRODUCER -> "PRODUCES_EVENT";
            case TABLE_READER -> "READS_TABLE";
            case TABLE_WRITER -> "WRITES_TABLE";
            case API_EXPOSURE -> "EXPOSES_API";
            case API_CALLER -> "CALLS_HTTP";
            case MESSAGE_OPERATION -> throw new IllegalArgumentException("Message operations are node facts");
        };
        List<RelationRow> rows = jdbc.sql(SELECT_RELATION + """
                          AND relation.relation_type = :relationType
                          AND (
                              lower(target.display_name) = lower(:identifier)
                              OR lower(target.stable_key) = lower(:identifier)
                              OR lower(target.stable_key) LIKE '%:' || lower(:identifier)
                              OR lower(COALESCE(target.attributes ->> 'topic', '')) = lower(:identifier)
                              OR lower(concat_ws('.',
                                  NULLIF(target.attributes ->> 'schema', ''),
                                  NULLIF(target.attributes ->> 'table', ''))) = lower(:identifier)
                              OR lower(target.attributes ->> 'table') = lower(:identifier)
                              OR lower(concat_ws(' ',
                                  NULLIF(target.attributes ->> 'httpMethod', ''),
                                  NULLIF(target.attributes ->> 'path', ''))) = lower(:identifier)
                          )
                        ORDER BY service.display_name, source.display_name, relation.id
                        LIMIT :limit
                        """)
                .param("serviceIds", serviceIds)
                .param("relationType", relationType)
                .param("identifier", intent.identifier())
                .param("limit", limit)
                .query(RELATION_MAPPER)
                .list();
        return candidates(rows, RetrievalResultType.STRUCTURED_FACT, EXACT_FACT_SCORE);
    }

    List<RetrievalCandidate> findRelations(String query, Set<UUID> serviceIds, int limit) {
        List<RelationRow> rows = jdbc.sql(SELECT_RELATION + """
                          AND to_tsvector(
                              'simple',
                              concat_ws(' ', service.display_name, relation.relation_type,
                                  relation.attributes::text, source.display_name, source.attributes::text,
                                  target.display_name, target.stable_key, target.attributes::text)
                          ) @@ websearch_to_tsquery('simple', :searchQuery)
                        ORDER BY relation.updated_at DESC, service.display_name, relation.id
                        LIMIT :limit
                        """)
                .param("serviceIds", serviceIds)
                .param("searchQuery", RetrievalSearchQuery.of(query))
                .param("limit", limit)
                .query(RELATION_MAPPER)
                .list();
        return candidates(rows, RetrievalResultType.GRAPH_RELATION, GRAPH_RELATION_SCORE);
    }

    private List<RetrievalCandidate> candidates(
            List<RelationRow> rows, RetrievalResultType type, double score) {
        Map<UUID, List<RetrievalEvidence>> evidence = evidenceLoader.forRelations(
                rows.stream().map(RelationRow::id).toList());
        return rows.stream()
                .map(row -> candidate(row, type, score, evidence.getOrDefault(row.id(), List.of())))
                .toList();
    }

    private static RetrievalCandidate candidate(
            RelationRow row,
            RetrievalResultType type,
            double score,
            List<RetrievalEvidence> evidence) {
        String action = switch (row.relationType()) {
            case "CONSUMES_EVENT" -> "consumes";
            case "PRODUCES_EVENT" -> "produces";
            case "READS_TABLE" -> "reads";
            case "WRITES_TABLE" -> "writes";
            case "REFERENCES_TABLE" -> "references";
            case "EXPOSES_API" -> "exposes";
            case "CALLS_HTTP" -> "calls";
            default -> row.relationType().toLowerCase(Locale.ROOT);
        };
        String content = row.serviceName() + " " + action + " " + row.targetName()
                + " via " + row.sourceName();
        return new RetrievalCandidate(
                "relation:" + row.id(),
                row.serviceId(),
                type,
                score,
                row.serviceName() + " · " + row.relationType(),
                content,
                evidence,
                new RetrievedRelation(
                        "relation:" + row.id(),
                        row.relationType(),
                        row.sourceName(),
                        row.targetName()));
    }

    private record RelationRow(
            UUID id,
            UUID serviceId,
            String serviceName,
            String relationType,
            String sourceName,
            String targetName,
            String targetKey) {}
}
