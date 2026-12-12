package kz.kazdream.archmind.indexing.infrastructure.persistence;

import kz.kazdream.archmind.indexing.application.port.out.IndexingFileStore;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.analysis.*;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.ActiveEvidenceWrite;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.ChunkEmbeddingWrite;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.ChunkEvidenceLink;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.NodeEvidenceLink;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.NodeWrite;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.RelationEvidenceLink;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations.RelationWrite;
import kz.kazdream.archmind.knowledge.domain.CodeChunk;
import kz.kazdream.archmind.knowledge.domain.EmbeddingStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Types;
import java.time.Instant;
import java.util.*;

@Repository
public class JdbcIndexingFileStore implements IndexingFileStore {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final KnowledgeWriteOperations writer;

    public JdbcIndexingFileStore(
            JdbcClient jdbc,
            ObjectMapper objectMapper,
            KnowledgeWriteOperations writer) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.writer = writer;
    }

    @Override
    public Optional<CurrentFile> findCurrent(UUID repositoryId, String path) {
        return jdbc.sql("""
                        SELECT id, content_hash, parser_version
                        FROM indexed_file
                        WHERE repository_id = :repositoryId
                          AND path = :path
                          AND retired_at IS NULL
                        """)
                .param("repositoryId", repositoryId)
                .param("path", path)
                .query((rs, row) -> new CurrentFile(
                        rs.getObject("id", UUID.class),
                        rs.getString("content_hash"),
                        rs.getString("parser_version")))
                .optional();
    }

    /**
     * Replaces a file whose active row the caller has not read. Indexing has read it by the time it
     * decides the file changed and hands it over, so this path exists for callers that have not; the
     * lookup is taken inside the same transaction as the write it belongs to.
     */
    @Override
    @Transactional
    public FileReplacement replace(
            IndexingJob job,
            IndexingFileInput file,
            String pathToRemove,
            String parserVersion,
            FileAnalysisResult analysis,
            FileTechnologyDetection technologyDetection,
            String embeddingModelIdentifier,
            Instant indexedAt) {
        return replace(
                job,
                file,
                findCurrent(job.repositoryId(), file.path()).orElse(null),
                pathToRemove,
                parserVersion,
                analysis,
                technologyDetection,
                embeddingModelIdentifier,
                indexedAt);
    }

    @Override
    @Transactional
    public FileReplacement replace(
            IndexingJob job,
            IndexingFileInput file,
            CurrentFile current,
            String pathToRemove,
            String parserVersion,
            FileAnalysisResult analysis,
            FileTechnologyDetection technologyDetection,
            String embeddingModelIdentifier,
            Instant indexedAt) {
        return replace(job, StagedReplacement.of(file, parserVersion, analysis, technologyDetection),
                current, pathToRemove, embeddingModelIdentifier, indexedAt);
    }

    @Override
    @Transactional
    public FileReplacement replay(IndexingJob job, StagedReplacement change,
                                  String embeddingModelIdentifier, Instant indexedAt) {
        return replace(job, change, findCurrent(job.repositoryId(), change.file().path()).orElse(null),
                null, embeddingModelIdentifier, indexedAt);
    }

    private FileReplacement replace(IndexingJob job, StagedReplacement change, CurrentFile current,
                                    String pathToRemove, String embeddingModelIdentifier, Instant indexedAt) {
        var file = change.file();
        var analysis = change.analysis();
        var parserVersion = change.parserVersion();
        var technologyDetection = change.technologies();
        requireMatchingIdentity(job, file);
        requireText(parserVersion, "parserVersion");
        requireText(embeddingModelIdentifier, "embeddingModelIdentifier");

        Map<ReusableEmbeddingKey, String> reusableEmbeddings = new HashMap<>();

        if (pathToRemove != null && !pathToRemove.equals(file.path())) {
            findCurrent(job.repositoryId(), pathToRemove)
                    .ifPresent(renamedFrom -> {
                        reusableEmbeddings.putAll(loadReusableEmbeddings(
                                renamedFrom.id(), embeddingModelIdentifier));
                        retireFile(renamedFrom.id(), indexedAt);
                    });
        }

        if (current != null) {
            reusableEmbeddings.putAll(loadReusableEmbeddings(current.id(), embeddingModelIdentifier));
            retireFile(current.id(), indexedAt);
        }

        UUID requestedFileId = UUID.randomUUID();
        UUID indexedFileId = jdbc.sql("""
                        INSERT INTO indexed_file (
                            id, indexed_commit_id, service_id, repository_id, commit_sha,
                            path, content_hash, language, byte_size, status,
                            parser_version, technology_signals,
                            indexed_at, retired_at, created_at, updated_at
                        ) VALUES (
                            :id, :indexedCommitId, :serviceId, :repositoryId, :commitSha,
                            :path, :contentHash, :language, :byteSize, 'INDEXED',
                            :parserVersion, CAST(:technologySignals AS jsonb),
                            :indexedAt, NULL, :indexedAt, :indexedAt
                        )
                        ON CONFLICT (indexed_commit_id, path)
                        DO UPDATE SET
                            content_hash = EXCLUDED.content_hash,
                            language = EXCLUDED.language,
                            byte_size = EXCLUDED.byte_size,
                            status = 'INDEXED',
                            parser_version = EXCLUDED.parser_version,
                            technology_signals = EXCLUDED.technology_signals,
                            indexed_at = EXCLUDED.indexed_at,
                            retired_at = NULL,
                            updated_at = EXCLUDED.updated_at
                        RETURNING id
                        """)
                .param("id", requestedFileId)
                .param("indexedCommitId", job.indexedCommitId())
                .param("serviceId", job.serviceId())
                .param("repositoryId", job.repositoryId())
                .param("commitSha", job.targetCommitSha())
                .param("path", file.path())
                .param("contentHash", file.contentHash())
                .param("language", file.language(), Types.VARCHAR)
                .param("byteSize", file.byteSize())
                .param("parserVersion", parserVersion)
                .param(
                        "technologySignals",
                        IndexingPersistenceSupport.json(objectMapper, technologyDetection.signals()))
                .param("indexedAt", IndexingPersistenceSupport.databaseTime(indexedAt))
                .query(UUID.class)
                .single();

        // Source replacement soft-retires chunks for the old branch. Returning to the
        // same SHA revives its file identity, so clear those rows before reusing chunk keys.
        if (!indexedFileId.equals(requestedFileId) && (current == null || !current.id().equals(indexedFileId))) {
            writer.retireKnowledgeForReplacement(indexedFileId, indexedAt);
        }

        Map<NodeReference, UUID> nodes = new HashMap<>();
        writeNodes(job, file, indexedFileId, analysis, nodes, indexedAt);
        writeRelations(job, file, indexedFileId, analysis, nodes, indexedAt);

        writeChunks(
                job, file, indexedFileId, analysis, reusableEmbeddings, embeddingModelIdentifier, indexedAt);

        return new FileReplacement(indexedFileId, analysis.chunks().size());
    }

    private void writeNodes(
            IndexingJob job,
            StagedReplacement.Metadata file,
            UUID indexedFileId,
            FileAnalysisResult analysis,
            Map<NodeReference, UUID> nodes,
            Instant indexedAt) {
        if (analysis.nodes().isEmpty()) {
            return;
        }

        List<AnalyzedNode> analyzed = analysis.nodes();
        List<NodeWrite> writes = new ArrayList<>(analyzed.size());
        List<ActiveEvidenceWrite> evidences = new ArrayList<>(analyzed.size());
        for (AnalyzedNode node : analyzed) {
            writes.add(new NodeWrite(
                    UUID.randomUUID(),
                    job.serviceId(),
                    node.type(),
                    node.stableKey(),
                    node.displayName(),
                    node.attributesJson(),
                    indexedAt));
            evidences.add(evidenceWrite(indexedFileId, job, file.path(), node.evidence(), indexedAt));
        }

        List<UUID> nodeIds = writer.upsertNodes(writes);
        for (int i = 0; i < analyzed.size(); i++) {
            nodes.put(analyzed.get(i).reference(), nodeIds.get(i));
        }

        List<UUID> evidenceIds = writer.upsertActiveEvidence(evidences);
        List<NodeEvidenceLink> links = new ArrayList<>(nodeIds.size());
        for (int i = 0; i < nodeIds.size(); i++) {
            links.add(new NodeEvidenceLink(
                    nodeIds.get(i), evidenceIds.get(i), analyzed.get(i).attributesJson()));
        }
        writer.attachNodeEvidence(job.serviceId(), links);
    }

    private void writeRelations(
            IndexingJob job,
            StagedReplacement.Metadata file,
            UUID indexedFileId,
            FileAnalysisResult analysis,
            Map<NodeReference, UUID> nodes,
            Instant indexedAt) {
        if (analysis.relations().isEmpty()) {
            return;
        }

        Map<NodeReference, UUID> resolved = resolveMissingNodes(job.serviceId(), analysis, nodes);

        List<RelationWrite> writes = new ArrayList<>(analysis.relations().size());
        List<ActiveEvidenceWrite> evidences = new ArrayList<>(analysis.relations().size());
        for (var relation : analysis.relations()) {
            writes.add(new RelationWrite(
                    UUID.randomUUID(),
                    job.serviceId(),
                    resolveNode(relation.source(), nodes, resolved),
                    resolveNode(relation.target(), nodes, resolved),
                    relation.type(),
                    relation.stableKey(),
                    relation.attributesJson(),
                    indexedAt));
            evidences.add(
                    evidenceWrite(indexedFileId, job, file.path(), relation.evidence(), indexedAt));
        }

        List<UUID> relationIds = writer.upsertRelations(writes);
        List<UUID> evidenceIds = writer.upsertActiveEvidence(evidences);
        List<RelationEvidenceLink> links = new ArrayList<>(relationIds.size());
        for (int i = 0; i < relationIds.size(); i++) {
            links.add(new RelationEvidenceLink(relationIds.get(i), evidenceIds.get(i)));
        }
        writer.attachRelationEvidence(job.serviceId(), links);
    }

    /**
     * Writes one file's chunks as three batches plus one evidence upsert per chunk, rather than
     * four statements per chunk. Evidence stays row by row because it has to return its id, and
     * the driver cannot report generated keys for a batch.
     */
    private void writeChunks(
            IndexingJob job,
            StagedReplacement.Metadata file,
            UUID indexedFileId,
            FileAnalysisResult analysis,
            Map<ReusableEmbeddingKey, String> reusableEmbeddings,
            String embeddingModelIdentifier,
            Instant indexedAt) {
        int chunkCount = analysis.chunks().size();
        if (chunkCount == 0) {
            return;
        }

        List<CodeChunk> rows = new ArrayList<>(chunkCount);
        List<ActiveEvidenceWrite> evidences = new ArrayList<>(chunkCount);
        List<ChunkEmbeddingWrite> embeddings = new ArrayList<>(chunkCount);

        for (var chunk : analysis.chunks()) {
            UUID chunkId = UUID.randomUUID();
            String reusableVector = reusableEmbeddings.get(new ReusableEmbeddingKey(
                    chunk.contentHash(),
                    chunk.parserName(),
                    chunk.parserVersion(),
                    chunk.chunkerVersion()));
            rows.add(new CodeChunk(
                    chunkId,
                    job.serviceId(),
                    indexedFileId,
                    chunk.stableKey(),
                    chunk.ordinal(),
                    chunk.startLine(),
                    chunk.endLine(),
                    chunk.content(),
                    chunk.searchableText(),
                    chunk.contentHash(),
                    chunk.parserName(),
                    chunk.parserVersion(),
                    chunk.chunkerVersion(),
                    null,
                    indexedAt,
                    indexedAt));
            evidences.add(evidenceWrite(
                    indexedFileId,
                    job,
                    file.path(),
                    new AnalyzedEvidence(
                            chunk.startLine(),
                            chunk.endLine(),
                            bounded("semantic-chunk:" + chunk.parserName(), 160),
                            bounded(chunk.parserVersion() + "/" + chunk.chunkerVersion(), 120),
                            1,
                            sha256("semantic-chunk:" + chunk.stableKey() + ":" + chunk.contentHash()
                                    + ":" + chunk.parserName() + ":" + chunk.parserVersion()
                                    + ":" + chunk.chunkerVersion())),
                    indexedAt));
            embeddings.add(new ChunkEmbeddingWrite(
                    UUID.randomUUID(),
                    chunkId,
                    embeddingModelIdentifier,
                    reusableVector == null ? EmbeddingStatus.PENDING : EmbeddingStatus.READY,
                    chunk.contentHash(),
                    reusableVector == null ? null : indexedAt,
                    reusableVector,
                    indexedAt));
        }

        writer.insertChunks(rows);

        List<UUID> evidenceIds = writer.upsertActiveEvidence(evidences);
        List<ChunkEvidenceLink> links = new ArrayList<>(chunkCount);
        for (int i = 0; i < chunkCount; i++) {
            links.add(new ChunkEvidenceLink(rows.get(i).id(), evidenceIds.get(i)));
        }
        writer.attachChunkEvidence(job.serviceId(), links);

        writer.insertChunkEmbeddings(embeddings);
    }

    @Override
    @Transactional
    public boolean deletePath(UUID serviceId, UUID repositoryId, String path, Instant deletedAt) {
        Optional<CurrentFile> current = findCurrent(repositoryId, path);
        if (current.isEmpty()) {
            return false;
        }
        retireFile(current.get().id(), deletedAt);
        return true;
    }

    @Override
    @Transactional
    public void removeUnsupportedFacts(UUID serviceId) {
        writer.removeUnsupportedFacts(serviceId);
    }

    @Override
    public List<String> findActiveSnapshotInputs(UUID repositoryId) {
        return jdbc.sql("""
                        SELECT path FROM indexed_file
                        WHERE repository_id = :repositoryId AND retired_at IS NULL
                          AND parser_version LIKE :snapshotVersion
                        ORDER BY path
                        """)
                .param("repositoryId", repositoryId)
                .param("snapshotVersion", SNAPSHOT_VERSION_PREFIX + "%")
                .query(String.class)
                .list();
    }

    @Override
    public List<String> findActivePaths(UUID repositoryId) {
        return jdbc.sql("""
                        SELECT path FROM indexed_file
                        WHERE repository_id = :repositoryId AND retired_at IS NULL
                        ORDER BY path
                        """)
                .param("repositoryId", repositoryId)
                .query(String.class)
                .list();
    }

    private static UUID resolveNode(
            NodeReference reference,
            Map<NodeReference, UUID> declaredHere,
            Map<NodeReference, UUID> resolved) {
        UUID known = declaredHere.get(reference);
        if (known != null) {
            return known;
        }
        UUID found = resolved.get(reference);
        if (found == null) {
            throw new IllegalArgumentException(
                    "relation references an unknown node: " + reference.stableKey());
        }
        return found;
    }

    /**
     * Looks up every relation endpoint this file did not declare, in one query rather than one
     * per endpoint. References that resolve to nothing are left out; the caller reports them as
     * it always did, when it reaches the relation that needed them.
     */
    private Map<NodeReference, UUID> resolveMissingNodes(
            UUID serviceId, FileAnalysisResult analysis, Map<NodeReference, UUID> declaredHere) {
        LinkedHashSet<NodeReference> missing = new LinkedHashSet<>();
        for (var relation : analysis.relations()) {
            if (!declaredHere.containsKey(relation.source())) {
                missing.add(relation.source());
            }
            if (!declaredHere.containsKey(relation.target())) {
                missing.add(relation.target());
            }
        }
        if (missing.isEmpty()) {
            return Map.of();
        }

        List<NodeReference> wanted = List.copyOf(missing);
        StringJoiner predicates = new StringJoiner("\n   OR ");
        for (int i = 0; i < wanted.size(); i++) {
            predicates.add(
                    "(service_id = :serviceId%1$d AND node_type = :type%1$d AND stable_key = :stableKey%1$d)"
                            .formatted(i));
        }

        var statement = jdbc.sql("""
                SELECT service_id, node_type, stable_key, id
                FROM architecture_node
                WHERE %s
                """.formatted(predicates));
        for (int i = 0; i < wanted.size(); i++) {
            NodeReference reference = wanted.get(i);
            statement = statement
                    .param("serviceId" + i, owningServiceId(serviceId, reference))
                    .param("type" + i, reference.type().name())
                    .param("stableKey" + i, reference.stableKey());
        }

        Map<NodeKey, UUID> byKey = new HashMap<>();
        statement
                .query((rs, row) -> Map.entry(
                        new NodeKey(
                                rs.getObject("service_id", UUID.class),
                                rs.getString("node_type"),
                                rs.getString("stable_key")),
                        rs.getObject("id", UUID.class)))
                .list()
                .forEach(entry -> byKey.put(entry.getKey(), entry.getValue()));

        Map<NodeReference, UUID> resolved = new HashMap<>();
        for (NodeReference reference : wanted) {
            UUID id = byKey.get(new NodeKey(
                    owningServiceId(serviceId, reference),
                    reference.type().name(),
                    reference.stableKey()));
            if (id != null) {
                resolved.put(reference, id);
            }
        }
        return resolved;
    }

    private static UUID owningServiceId(UUID serviceId, NodeReference reference) {
        return reference.ownerServiceId() == null ? serviceId : reference.ownerServiceId();
    }

    private record NodeKey(UUID serviceId, String type, String stableKey) {}

    private static ActiveEvidenceWrite evidenceWrite(
            UUID indexedFileId,
            IndexingJob job,
            String path,
            AnalyzedEvidence evidence,
            Instant at) {
        return new ActiveEvidenceWrite(
                UUID.randomUUID(),
                job.serviceId(),
                indexedFileId,
                job.repositoryId(),
                path,
                evidence.startLine(),
                evidence.endLine(),
                job.targetCommitSha(),
                evidence.analyzerName(),
                evidence.analyzerVersion(),
                evidence.confidence(),
                evidence.fingerprint(),
                at);
    }

    private void retireFile(UUID indexedFileId, Instant retiredAt) {
        writer.retireKnowledgeForReplacement(indexedFileId, retiredAt);
        int updated = jdbc.sql("""
                        UPDATE indexed_file
                        SET status = 'RETIRED', retired_at = :at, updated_at = :at
                        WHERE id = :indexedFileId AND retired_at IS NULL
                        """)
                .param("at", IndexingPersistenceSupport.databaseTime(retiredAt))
                .param("indexedFileId", indexedFileId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("active indexed file not found: " + indexedFileId);
        }
    }

    private Map<ReusableEmbeddingKey, String> loadReusableEmbeddings(
            UUID indexedFileId, String modelIdentifier) {
        Map<ReusableEmbeddingKey, String> result = new HashMap<>();
        jdbc.sql("""
                        SELECT chunk.content_hash,
                               chunk.parser_name,
                               chunk.parser_version,
                               chunk.chunker_version,
                               embedding.embedding::text AS embedding
                        FROM code_chunk chunk
                        JOIN chunk_embedding embedding ON embedding.chunk_id = chunk.id
                        WHERE chunk.indexed_file_id = :indexedFileId
                          AND chunk.retired_at IS NULL
                          AND embedding.model_identifier = :modelIdentifier
                          AND embedding.status = 'READY'
                          AND embedding.source_content_hash = chunk.content_hash
                        ORDER BY chunk.ordinal
                        """)
                .param("indexedFileId", indexedFileId)
                .param("modelIdentifier", modelIdentifier)
                .query((rs, row) -> Map.entry(
                        new ReusableEmbeddingKey(
                                rs.getString("content_hash"),
                                rs.getString("parser_name"),
                                rs.getString("parser_version"),
                                rs.getString("chunker_version")),
                        rs.getString("embedding")))
                .list()
                .forEach(entry -> result.putIfAbsent(entry.getKey(), entry.getValue()));
        return result;
    }

    private static void requireMatchingIdentity(IndexingJob job, StagedReplacement.Metadata file) {
        if (!job.serviceId().equals(file.serviceId())
                || !job.repositoryId().equals(file.repositoryId())
                || !job.branch().equals(file.branch())
                || !job.targetCommitSha().equals(file.commitSha())) {
            throw new IllegalArgumentException("file identity does not match indexing job");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    private static String sha256(String content) {
        return ContentDigest.sha256(content);
    }

    private static String bounded(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private record ReusableEmbeddingKey(
            String contentHash,
            String parserName,
            String parserVersion,
            String chunkerVersion) {}
}
