package kz.kazdream.archmind.knowledge.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.ArchitectureRelation;
import kz.kazdream.archmind.knowledge.domain.CodeChunk;
import kz.kazdream.archmind.knowledge.domain.EmbeddingLifecycle;
import kz.kazdream.archmind.knowledge.domain.EmbeddingStatus;
import kz.kazdream.archmind.knowledge.domain.Evidence;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;

/**
 * Shared outgoing port for knowledge and provenance mutations.
 *
 * <p>The persistence implementation is intentionally package-private to its
 * adapter. Indexing and knowledge repository facades retain transaction
 * ownership and expose only their existing application ports.
 */
public interface KnowledgeWriteOperations {

    ArchitectureNode upsertNode(ArchitectureNode node);

    /**
     * Upserts one file's nodes in a single statement, returning ids positionally aligned with
     * {@code nodes}. Rows repeating a {@code (serviceId, type, stableKey)} triple collapse to
     * one, as they must: Postgres rejects a statement touching a row twice on conflict.
     */
    List<UUID> upsertNodes(List<NodeWrite> nodes);

    ArchitectureRelation upsertRelation(ArchitectureRelation relation);

    List<UUID> upsertRelations(List<RelationWrite> relations);

    Evidence upsertEvidence(Evidence evidence);

    /**
     * Upserts one file's evidence in a single statement and returns the ids positionally aligned
     * with {@code evidences}.
     *
     * <p>Rows repeating a {@code (indexedFileId, fingerprint)} pair collapse to one stored row,
     * last one winning, and every input position holding that pair receives its id. Postgres
     * rejects a statement whose {@code ON CONFLICT DO UPDATE} would touch a row twice, so this
     * collapsing is what keeps repeated fingerprints from failing the write.
     */
    List<UUID> upsertActiveEvidence(List<ActiveEvidenceWrite> evidences);

    void attachNodeEvidence(
            UUID serviceId,
            UUID nodeId,
            UUID evidenceId,
            String observedAttributes);

    void attachNodeEvidence(UUID serviceId, List<NodeEvidenceLink> links);

    void attachRelationEvidence(UUID serviceId, UUID relationId, UUID evidenceId);

    void attachRelationEvidence(UUID serviceId, List<RelationEvidenceLink> links);

    /**
     * Inserts chunks belonging to one indexed file in a single JDBC batch. Callers still own
     * the transaction; the batch exists to collapse round-trips, not to widen the write.
     */
    void insertChunks(List<CodeChunk> chunks);

    CodeChunk upsertChunk(CodeChunk chunk);

    void attachChunkEvidence(UUID serviceId, List<ChunkEvidenceLink> links);

    void insertChunkEmbeddings(List<ChunkEmbeddingWrite> embeddings);

    EmbeddingLifecycle upsertEmbeddingLifecycle(EmbeddingLifecycle embedding);

    boolean transitionEmbedding(
            UUID embeddingId,
            EmbeddingStatus expected,
            EmbeddingStatus next,
            Instant transitionedAt,
            String error,
            String vectorLiteral);

    void retireKnowledgeForReplacement(UUID indexedFileId, Instant retiredAt);

    void retireFileKnowledge(UUID indexedFileId, Instant retiredAt);

    void removeUnsupportedFacts(UUID serviceId);

    record NodeWrite(
            UUID id,
            UUID serviceId,
            NodeType type,
            String stableKey,
            String displayName,
            String attributes,
            Instant writtenAt) {}

    record RelationWrite(
            UUID id,
            UUID serviceId,
            UUID sourceNodeId,
            UUID targetNodeId,
            RelationType type,
            String stableKey,
            String attributes,
            Instant writtenAt) {}

    record NodeEvidenceLink(UUID nodeId, UUID evidenceId, String observedAttributes) {}

    record RelationEvidenceLink(UUID relationId, UUID evidenceId) {}

    record ChunkEvidenceLink(UUID chunkId, UUID evidenceId) {}

    record ChunkEmbeddingWrite(
            UUID id,
            UUID chunkId,
            String modelIdentifier,
            EmbeddingStatus status,
            String sourceContentHash,
            Instant readyAt,
            String vectorLiteral,
            Instant writtenAt) {}

    record ActiveEvidenceWrite(
            UUID id,
            UUID serviceId,
            UUID indexedFileId,
            UUID repositoryId,
            String filePath,
            int startLine,
            int endLine,
            String commitSha,
            String analyzerName,
            String analyzerVersion,
            double confidence,
            String fingerprint,
            Instant writtenAt) {}
}
