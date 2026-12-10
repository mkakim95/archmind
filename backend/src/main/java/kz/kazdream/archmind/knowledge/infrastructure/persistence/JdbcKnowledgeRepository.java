package kz.kazdream.archmind.knowledge.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import kz.kazdream.archmind.infrastructure.persistence.PgVectorCodec;
import kz.kazdream.archmind.knowledge.application.port.out.ArchitectureKnowledgeRepository;
import kz.kazdream.archmind.knowledge.application.port.out.ChunkRepository;
import kz.kazdream.archmind.knowledge.application.port.out.FileKnowledgeRepository;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations;
import kz.kazdream.archmind.knowledge.application.port.out.SavedNodeObservation;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.ArchitectureRelation;
import kz.kazdream.archmind.knowledge.domain.CodeChunk;
import kz.kazdream.archmind.knowledge.domain.EmbeddingLifecycle;
import kz.kazdream.archmind.knowledge.domain.EmbeddingStatus;
import kz.kazdream.archmind.knowledge.domain.Evidence;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcKnowledgeRepository
        implements ArchitectureKnowledgeRepository, ChunkRepository, FileKnowledgeRepository {

    private final JdbcClient jdbc;
    private final KnowledgeWriteOperations writer;

    public JdbcKnowledgeRepository(JdbcClient jdbc, KnowledgeWriteOperations writer) {
        this.jdbc = jdbc;
        this.writer = writer;
    }

    @Override
    public ArchitectureNode upsertNode(ArchitectureNode node) {
        return writer.upsertNode(node);
    }

    @Override
    public ArchitectureRelation upsertRelation(ArchitectureRelation relation) {
        return writer.upsertRelation(relation);
    }

    @Override
    @Transactional
    public SavedNodeObservation upsertNodeWithEvidence(
            ArchitectureNode observation,
            Evidence evidence) {
        Objects.requireNonNull(observation, "observation");
        Objects.requireNonNull(evidence, "evidence");
        if (!observation.serviceId().equals(evidence.serviceId())) {
            throw new IllegalArgumentException(
                    "node observation and evidence must belong to the same service");
        }
        ArchitectureNode savedNode = upsertNode(observation);
        Evidence saved = writer.upsertEvidence(evidence);
        writer.attachNodeEvidence(
                saved.serviceId(),
                savedNode.id(),
                saved.id(),
                observation.attributesJson());
        return new SavedNodeObservation(savedNode, saved);
    }

    @Override
    @Transactional
    public Evidence attachRelationEvidence(UUID relationId, Evidence evidence) {
        Evidence saved = writer.upsertEvidence(evidence);
        writer.attachRelationEvidence(saved.serviceId(), relationId, saved.id());
        return saved;
    }

    @Override
    public List<Evidence> findActiveEvidenceForRelation(UUID relationId) {
        return jdbc.sql("""
                        SELECT e.id, e.service_id, e.indexed_file_id, e.repository_id,
                               e.file_path, e.start_line, e.end_line, e.commit_sha,
                               e.analyzer_name, e.analyzer_version, e.confidence,
                               e.fingerprint, e.retired_at, e.created_at
                        FROM architecture_relation_evidence link
                        JOIN evidence e ON e.id = link.evidence_id
                        WHERE link.relation_id = :relationId
                          AND e.retired_at IS NULL
                        ORDER BY e.confidence DESC, e.file_path, e.start_line
                        """)
                .param("relationId", relationId)
                .query(KnowledgeJdbcMapper.EVIDENCE)
                .list();
    }

    @Override
    public boolean isRelationSupported(UUID relationId) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM supported_architecture_relation
                            WHERE id = :relationId
                        )
                        """)
                .param("relationId", relationId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public CodeChunk save(CodeChunk chunk) {
        return writer.upsertChunk(chunk);
    }

    @Override
    public List<CodeChunk> searchText(UUID serviceId, String query, int limit) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }
        if (limit < 1 || limit > 200) {
            throw new IllegalArgumentException("limit must be between 1 and 200");
        }
        return jdbc.sql("""
                        SELECT id, service_id, indexed_file_id, stable_key, ordinal,
                               start_line, end_line, content, searchable_text, content_hash,
                               parser_name, parser_version, chunker_version, retired_at,
                               created_at, updated_at
                        FROM active_code_chunk chunk
                        WHERE chunk.service_id = :serviceId
                          AND chunk.search_vector @@ plainto_tsquery('simple', :query)
                          AND EXISTS (
                              SELECT 1 FROM chunk_embedding embedding
                              WHERE embedding.chunk_id = chunk.id
                                AND embedding.model_identifier = :modelIdentifier
                                AND embedding.status = 'READY'
                          )
                          AND NOT EXISTS (
                              SELECT 1 FROM chunk_embedding embedding
                              WHERE embedding.chunk_id = chunk.id
                                AND embedding.model_identifier = :modelIdentifier
                                AND embedding.status <> 'READY'
                          )
                        ORDER BY ts_rank(chunk.search_vector, plainto_tsquery('simple', :query)) DESC,
                                 chunk.indexed_file_id, chunk.ordinal
                        LIMIT :limit
                        """)
                .param("serviceId", serviceId)
                .param("query", query)
                .param("modelIdentifier", EmbeddingProperties.APPROVED_MODEL)
                .param("limit", limit)
                .query(KnowledgeJdbcMapper.CHUNK)
                .list();
    }

    @Override
    public EmbeddingLifecycle saveEmbeddingLifecycle(EmbeddingLifecycle embedding) {
        if (embedding.status() == EmbeddingStatus.READY) {
            throw new IllegalArgumentException(
                    "READY embedding lifecycle must be written with its vector transition");
        }
        return writer.upsertEmbeddingLifecycle(embedding);
    }

    @Override
    public boolean transitionEmbedding(
            UUID embeddingId,
            EmbeddingStatus expected,
            EmbeddingStatus next,
            Instant transitionedAt,
            String error,
            float[] vector) {
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(transitionedAt, "transitionedAt");
        if (!expected.canTransitionTo(next)) {
            throw new IllegalArgumentException(
                    "invalid embedding transition " + expected + " -> " + next);
        }
        if (next == EmbeddingStatus.FAILED && (error == null || error.isBlank())) {
            throw new IllegalArgumentException("FAILED transition requires an error");
        }
        if (next == EmbeddingStatus.READY
                && (vector == null || vector.length != EmbeddingProperties.APPROVED_DIMENSIONS)) {
            throw new IllegalArgumentException("READY transition requires a 768-dimension vector");
        }

        return writer.transitionEmbedding(
                embeddingId,
                expected,
                next,
                transitionedAt,
                error,
                next == EmbeddingStatus.READY ? PgVectorCodec.toCosineLiteral(vector) : null);
    }

    @Override
    @Transactional
    public void retireFileKnowledge(UUID indexedFileId, Instant retiredAt) {
        Objects.requireNonNull(indexedFileId, "indexedFileId");
        Objects.requireNonNull(retiredAt, "retiredAt");

        writer.retireFileKnowledge(indexedFileId, retiredAt);
    }
}
