package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.PathRetrievalProperties;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPathCandidateQuery {

    private final JdbcClient jdbc;
    private final PathRetrievalProperties properties;

    public JdbcPathCandidateQuery(JdbcClient jdbc, PathRetrievalProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    List<PathCandidate> find(PathRetrievalRequest request) {
        double pruningFloor = properties.minimumInteractionConfidence()
                * Math.pow(0.9, properties.maxInteractions() - 1);
        return jdbc.sql("""
                        WITH RECURSIVE directed_edge AS (
                            SELECT interaction.id AS interaction_id,
                                   'SERVICE'::TEXT AS source_kind,
                                   interaction.service_id AS source_id,
                                   'RESOURCE'::TEXT AS target_kind,
                                   interaction.resource_id AS target_id,
                                   interaction.confidence
                            FROM active_service_resource_interaction interaction
                            WHERE interaction.service_id IN (:serviceIds)
                              AND interaction.status = 'CONFIRMED'
                              AND interaction.confidence >= :minimumConfidence
                              AND interaction.attributes ->> 'direction' = 'SERVICE_TO_RESOURCE'
                            UNION ALL
                            SELECT interaction.id,
                                   'RESOURCE'::TEXT,
                                   interaction.resource_id,
                                   'SERVICE'::TEXT,
                                   interaction.service_id,
                                   interaction.confidence
                            FROM active_service_resource_interaction interaction
                            WHERE interaction.service_id IN (:serviceIds)
                              AND interaction.status = 'CONFIRMED'
                              AND interaction.confidence >= :minimumConfidence
                              AND interaction.attributes ->> 'direction' = 'RESOURCE_TO_SERVICE'
                        ), candidate_evidence AS (
                            SELECT evidence.repository_id,
                                   evidence.commit_sha,
                                   evidence.file_path,
                                   evidence.start_line,
                                   evidence.end_line
                            FROM active_evidence evidence
                            WHERE evidence.id IN (:seedEvidenceIds)
                        ), evidence_seeded_interaction AS (
                            SELECT DISTINCT interaction.id,
                                   interaction.service_id,
                                   interaction.resource_id
                            FROM active_service_resource_interaction interaction
                            JOIN service_resource_interaction_evidence support
                              ON support.interaction_id = interaction.id
                            JOIN active_evidence interaction_evidence
                              ON interaction_evidence.id = support.evidence_id
                            JOIN candidate_evidence candidate
                              ON candidate.repository_id = interaction_evidence.repository_id
                             AND candidate.commit_sha = interaction_evidence.commit_sha
                             AND candidate.file_path = interaction_evidence.file_path
                             AND candidate.start_line <= interaction_evidence.end_line
                             AND candidate.end_line >= interaction_evidence.start_line
                            WHERE interaction.service_id IN (:serviceIds)
                        ), seed_vertex AS (
                            SELECT 'SERVICE'::TEXT AS vertex_kind,
                                   service.id AS vertex_id,
                                   CASE
                                       WHEN :exactIdentifier <> ''
                                         AND (
                                             lower(service.display_name) = lower(:exactIdentifier)
                                             OR lower(service.stable_key) = lower(:exactIdentifier)
                                         )
                                           THEN TRUE
                                       ELSE FALSE
                                   END AS exact_seed
                            FROM registered_service service
                            WHERE service.id IN (:serviceIds)
                              AND (
                                  position(lower(service.display_name) IN lower(:query)) > 0
                                  OR position(lower(service.stable_key) IN lower(:query)) > 0
                                  OR (:exactIdentifier <> ''
                                      AND (
                                          lower(service.display_name) = lower(:exactIdentifier)
                                          OR lower(service.stable_key) = lower(:exactIdentifier)
                                      ))
                                  OR EXISTS (
                                      SELECT 1
                                      FROM evidence_seeded_interaction seeded
                                      WHERE seeded.service_id = service.id
                                  )
                              )
                            UNION
                            SELECT 'RESOURCE'::TEXT,
                                   resource.id,
                                   CASE
                                       WHEN :exactIdentifier <> '' AND (
                                           lower(resource.canonical_key) = lower(:exactIdentifier)
                                           OR lower(resource.display_name) = lower(:exactIdentifier)
                                           OR lower(resource.attributes::TEXT) LIKE
                                               '%' || lower(:exactIdentifier) || '%'
                                       ) THEN TRUE
                                       ELSE FALSE
                                   END
                            FROM canonical_architecture_resource resource
                            WHERE EXISTS (
                                SELECT 1
                                FROM active_service_resource_interaction interaction
                                WHERE interaction.resource_id = resource.id
                                  AND interaction.service_id IN (:serviceIds)
                                  AND interaction.status = 'CONFIRMED'
                            )
                              AND (
                                  position(lower(resource.canonical_key) IN lower(:query)) > 0
                                  OR position(lower(resource.display_name) IN lower(:query)) > 0
                                  OR (:exactIdentifier <> '' AND (
                                      lower(resource.canonical_key) = lower(:exactIdentifier)
                                      OR lower(resource.display_name) = lower(:exactIdentifier)
                                      OR lower(resource.attributes::TEXT) LIKE
                                          '%' || lower(:exactIdentifier) || '%'
                                  ))
                                  OR EXISTS (
                                      SELECT 1
                                      FROM evidence_seeded_interaction seeded
                                      WHERE seeded.resource_id = resource.id
                                  )
                                  OR EXISTS (
                                      SELECT 1
                                      FROM regexp_split_to_table(lower(:query), '[^[:alnum:]_.:/{}-]+') token
                                      WHERE length(token) >= 3
                                        AND (
                                            position(token IN lower(resource.canonical_key)) > 0
                                            OR position(token IN lower(resource.display_name)) > 0
                                        )
                                  )
                              )
                        ), walk (
                            seed_kind,
                            seed_id,
                            vertex_kind,
                            vertex_id,
                            interaction_ids,
                            service_ids,
                            step_count,
                            minimum_confidence,
                            exact_seed
                        ) AS (
                            SELECT seed.vertex_kind,
                                   seed.vertex_id,
                                   seed.vertex_kind,
                                   seed.vertex_id,
                                   ARRAY[]::UUID[],
                                   CASE WHEN seed.vertex_kind = 'SERVICE'
                                       THEN ARRAY[seed.vertex_id]::UUID[]
                                       ELSE ARRAY[]::UUID[]
                                   END,
                                   0,
                                   1.0::NUMERIC,
                                   seed.exact_seed
                            FROM seed_vertex seed
                            UNION ALL
                            SELECT walk.seed_kind,
                                   walk.seed_id,
                                   edge.target_kind,
                                   edge.target_id,
                                   array_append(walk.interaction_ids, edge.interaction_id),
                                   CASE
                                       WHEN edge.target_kind = 'SERVICE'
                                         AND NOT edge.target_id = ANY(walk.service_ids)
                                           THEN array_append(walk.service_ids, edge.target_id)
                                       ELSE walk.service_ids
                                   END,
                                   walk.step_count + 1,
                                   LEAST(walk.minimum_confidence, edge.confidence),
                                   walk.exact_seed
                            FROM walk
                            JOIN directed_edge edge
                              ON edge.source_kind = walk.vertex_kind
                             AND edge.source_id = walk.vertex_id
                            WHERE walk.step_count < :maxInteractions
                              AND LEAST(walk.minimum_confidence, edge.confidence)
                                  * POWER(0.9, walk.step_count) >= :pruningFloor
                        )
                        SEARCH DEPTH FIRST BY vertex_kind, vertex_id SET traversal_order
                        CYCLE vertex_kind, vertex_id SET cycle_detected USING cycle_path
                        SELECT interaction_ids, exact_seed
                        FROM walk
                        WHERE NOT cycle_detected
                          AND vertex_kind = 'SERVICE'
                          AND step_count >= 2
                          AND cardinality(service_ids) >= 2
                        ORDER BY (
                                     minimum_confidence * POWER(0.9, step_count - 1)
                                     + CASE WHEN exact_seed THEN 0.05 ELSE 0 END
                                 ) DESC,
                                 step_count,
                                 interaction_ids::TEXT
                        LIMIT :candidateLimit
                        """)
                .param("serviceIds", request.serviceIds())
                .param("minimumConfidence", properties.minimumInteractionConfidence())
                .param(
                        "exactIdentifier",
                        request.exactIdentifier() == null ? "" : request.exactIdentifier())
                .param("query", request.query())
                .param(
                        "seedEvidenceIds",
                        request.seedEvidenceIds().isEmpty()
                                ? Set.of(new UUID(0L, 0L))
                                : request.seedEvidenceIds())
                .param("maxInteractions", properties.maxInteractions())
                .param("pruningFloor", pruningFloor)
                .param("candidateLimit", properties.limit() * 4)
                .query((rs, rowNumber) -> new PathCandidate(
                        uuidArray(rs.getArray("interaction_ids")),
                        rs.getBoolean("exact_seed")))
                .list();
    }

    private static List<UUID> uuidArray(Array sqlArray) throws SQLException {
        if (sqlArray == null) {
            return List.of();
        }
        Object raw = sqlArray.getArray();
        if (raw instanceof UUID[] values) {
            return List.of(values);
        }
        Object[] values = (Object[]) raw;
        List<UUID> result = new ArrayList<>(values.length);
        for (Object value : values) {
            result.add(value instanceof UUID uuid ? uuid : UUID.fromString(value.toString()));
        }
        return List.copyOf(result);
    }
}

record PathCandidate(List<UUID> interactionIds, boolean exactSeed) {

    PathCandidate {
        interactionIds = List.copyOf(interactionIds);
    }
}
