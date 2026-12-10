package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.IndexingTechnologySummaryStore;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.technology.RepositoryTechnologyAggregator;
import kz.kazdream.archmind.indexing.domain.technology.RepositoryTechnologyAggregator.DetectedProperty;
import kz.kazdream.archmind.indexing.domain.technology.RepositoryTechnologyAggregator.Observation;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCategory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcIndexingTechnologySummaryStore implements IndexingTechnologySummaryStore {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public JdbcIndexingTechnologySummaryStore(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public void recordTechnologySummary(IndexingJob job, Instant detectedAt) {
        if (job == null) {
            throw new IllegalArgumentException("job must not be null");
        }
        if (detectedAt == null) {
            throw new IllegalArgumentException("detectedAt must not be null");
        }
        boolean incompleteBaseline = jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM indexed_file
                            WHERE repository_id = :repositoryId
                              AND retired_at IS NULL
                              AND technology_signals IS NULL
                        )
                        """)
                .param("repositoryId", job.repositoryId())
                .query(Boolean.class)
                .single();
        List<Observation> observations = incompleteBaseline
                ? List.of()
                : jdbc.sql("""
                        SELECT file.id AS indexed_file_id,
                               file.indexed_commit_id,
                               file.commit_sha,
                               file.path,
                               signal -> 'candidate' ->> 'category' AS category,
                               signal -> 'candidate' ->> 'name' AS candidate_name,
                               signal -> 'candidate' ->> 'version' AS candidate_version,
                               CAST(signal ->> 'confidence' AS double precision) AS confidence,
                               CAST(signal ->> 'dominanceWeight' AS bigint) AS dominance_weight,
                               CAST(signal ->> 'sourceLine' AS integer) AS source_line,
                               signal ->> 'detectorName' AS detector_name,
                               signal ->> 'detectorVersion' AS detector_version
                        FROM indexed_file file
                        CROSS JOIN LATERAL jsonb_array_elements(file.technology_signals) signal
                        WHERE file.repository_id = :repositoryId
                          AND file.retired_at IS NULL
                        ORDER BY file.path,
                                 category,
                                 candidate_name,
                                 candidate_version NULLS LAST,
                                 detector_name
                        """)
                .param("repositoryId", job.repositoryId())
                .query((resultSet, rowNumber) -> new Observation(
                        resultSet.getObject("indexed_file_id", UUID.class),
                        resultSet.getObject("indexed_commit_id", UUID.class),
                        resultSet.getString("commit_sha"),
                        resultSet.getString("path"),
                        TechnologyCategory.valueOf(resultSet.getString("category")),
                        resultSet.getString("candidate_name"),
                        resultSet.getString("candidate_version"),
                        resultSet.getDouble("confidence"),
                        resultSet.getLong("dominance_weight"),
                        resultSet.getObject("source_line", Integer.class),
                        resultSet.getString("detector_name"),
                        resultSet.getString("detector_version")))
                .list();

        List<DetectedProperty> properties =
                RepositoryTechnologyAggregator.aggregate(observations);
        jdbc.sql("""
                        DELETE FROM indexed_commit_detected_property
                        WHERE indexed_commit_id = :indexedCommitId
                        """)
                .param("indexedCommitId", job.indexedCommitId())
                .update();
        for (int index = 0; index < properties.size(); index++) {
            DetectedProperty property = properties.get(index);
            jdbc.sql("""
                            INSERT INTO indexed_commit_detected_property (
                                indexed_commit_id, ordinal, property_key, property_value,
                                confidence, dominance_weight, supporting_signal_count,
                                evidence, created_at
                            ) VALUES (
                                :indexedCommitId, :ordinal, :propertyKey, :propertyValue,
                                :confidence, :dominanceWeight, :supportingSignalCount,
                                CAST(:evidence AS jsonb), :createdAt
                            )
                            """)
                    .param("indexedCommitId", job.indexedCommitId())
                    .param("ordinal", index + 1)
                    .param("propertyKey", property.key())
                    .param("propertyValue", property.value())
                    .param("confidence", property.confidence())
                    .param("dominanceWeight", property.dominanceWeight())
                    .param("supportingSignalCount", property.supportingSignalCount())
                    .param("evidence", technologyEvidence(job, property))
                    .param("createdAt", IndexingPersistenceSupport.databaseTime(detectedAt))
                    .update();
        }
    }

    private String technologyEvidence(IndexingJob job, DetectedProperty property) {
        List<Map<String, Object>> evidence = property.evidence().stream()
                .map(observation -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("serviceId", job.serviceId().toString());
                    item.put("repositoryId", job.repositoryId().toString());
                    item.put("indexedCommitId", observation.indexedCommitId().toString());
                    item.put("commitSha", observation.commitSha());
                    item.put("indexedFileId", observation.indexedFileId().toString());
                    item.put("path", observation.path());
                    if (observation.sourceLine() != null) {
                        item.put("startLine", observation.sourceLine());
                        item.put("endLine", observation.sourceLine());
                    }
                    item.put("detector", observation.detectorName());
                    item.put("detectorVersion", observation.detectorVersion());
                    item.put("confidence", observation.confidence());
                    item.put("dominanceWeight", observation.dominanceWeight());
                    return item;
                })
                .toList();
        return IndexingPersistenceSupport.json(objectMapper, evidence);
    }
}
