package kz.kazdream.archmind.knowledge.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.function.Function;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.ArchitectureRelation;
import kz.kazdream.archmind.knowledge.domain.CodeChunk;
import kz.kazdream.archmind.knowledge.domain.EmbeddingLifecycle;
import kz.kazdream.archmind.knowledge.domain.EmbeddingStatus;
import kz.kazdream.archmind.knowledge.domain.Evidence;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
final class JdbcKnowledgeWriter implements KnowledgeWriteOperations {

    private static final String INSERT_CHUNK_SQL = """
            INSERT INTO code_chunk (
                id, service_id, indexed_file_id, stable_key, ordinal,
                start_line, end_line, content, searchable_text, content_hash,
                parser_name, parser_version, chunker_version,
                created_at, updated_at
            ) VALUES (
                :id, :serviceId, :indexedFileId, :stableKey, :ordinal,
                :startLine, :endLine, :content, :searchableText, :contentHash,
                :parserName, :parserVersion, :chunkerVersion, :at, :at
            )
            """;

    private static final String ATTACH_CHUNK_EVIDENCE_SQL = """
            INSERT INTO code_chunk_evidence (service_id, chunk_id, evidence_id)
            VALUES (:serviceId, :chunkId, :evidenceId)
            ON CONFLICT DO NOTHING
            """;

    private static final String INSERT_CHUNK_EMBEDDING_SQL = """
            INSERT INTO chunk_embedding (
                id, chunk_id, model_identifier, status, source_content_hash,
                attempt_count, requested_at, ready_at, embedding,
                available_at, created_at, updated_at
            ) VALUES (
                :id, :chunkId, :modelIdentifier, :status, :contentHash,
                0, :at, :readyAt, CAST(:embedding AS vector), :at, :at, :at
            )
            """;

    /**
     * Rows per statement. The bind count grows with the page and Postgres caps a statement at
     * 65535 binds; the widest row here is thirteen, so this stays far below.
     */
    private static final int UPSERT_PAGE_SIZE = 256;

    private static final MultiRowUpsert<ActiveEvidenceWrite> EVIDENCE_UPSERT = new MultiRowUpsert<>(
            """
            INSERT INTO evidence (
                id, service_id, indexed_file_id, repository_id, file_path,
                start_line, end_line, commit_sha, analyzer_name,
                analyzer_version, confidence, fingerprint, retired_at, created_at
            ) VALUES
                %s
            ON CONFLICT (indexed_file_id, fingerprint)
            DO UPDATE SET
                start_line = EXCLUDED.start_line,
                end_line = EXCLUDED.end_line,
                analyzer_name = EXCLUDED.analyzer_name,
                analyzer_version = EXCLUDED.analyzer_version,
                confidence = EXCLUDED.confidence,
                retired_at = NULL
            RETURNING id, indexed_file_id, fingerprint
            """,
            "(:id%1$d, :serviceId%1$d, :indexedFileId%1$d, :repositoryId%1$d, :filePath%1$d,"
                    + " :startLine%1$d, :endLine%1$d, :commitSha%1$d, :analyzerName%1$d,"
                    + " :analyzerVersion%1$d, :confidence%1$d, :fingerprint%1$d, NULL, :at%1$d)",
            evidence -> List.of(evidence.indexedFileId(), evidence.fingerprint()),
            (parameters, evidence, i) -> parameters
                    .addValue("id" + i, evidence.id())
                    .addValue("serviceId" + i, evidence.serviceId())
                    .addValue("indexedFileId" + i, evidence.indexedFileId())
                    .addValue("repositoryId" + i, evidence.repositoryId())
                    .addValue("filePath" + i, evidence.filePath())
                    .addValue("startLine" + i, evidence.startLine())
                    .addValue("endLine" + i, evidence.endLine())
                    .addValue("commitSha" + i, evidence.commitSha())
                    .addValue("analyzerName" + i, evidence.analyzerName())
                    .addValue("analyzerVersion" + i, evidence.analyzerVersion())
                    .addValue("confidence" + i, evidence.confidence())
                    .addValue("fingerprint" + i, evidence.fingerprint())
                    .addValue("at" + i, databaseTime(evidence.writtenAt())),
            resultSet -> List.of(
                    resultSet.getObject("indexed_file_id", UUID.class),
                    resultSet.getString("fingerprint")));

    private static final MultiRowUpsert<NodeWrite> NODE_UPSERT = new MultiRowUpsert<>(
            """
            INSERT INTO architecture_node (
                id, service_id, node_type, stable_key, display_name,
                attributes, created_at, updated_at
            ) VALUES
                %s
            ON CONFLICT (service_id, node_type, stable_key)
            DO UPDATE SET
                display_name = EXCLUDED.display_name,
                attributes = EXCLUDED.attributes,
                updated_at = EXCLUDED.updated_at
            RETURNING id, service_id, node_type, stable_key
            """,
            "(:id%1$d, :serviceId%1$d, :type%1$d, :stableKey%1$d, :displayName%1$d,"
                    + " CAST(:attributes%1$d AS jsonb), :at%1$d, :at%1$d)",
            node -> List.of(node.serviceId(), node.type().name(), node.stableKey()),
            (parameters, node, i) -> parameters
                    .addValue("id" + i, node.id())
                    .addValue("serviceId" + i, node.serviceId())
                    .addValue("type" + i, node.type().name())
                    .addValue("stableKey" + i, node.stableKey())
                    .addValue("displayName" + i, node.displayName())
                    .addValue("attributes" + i, node.attributes())
                    .addValue("at" + i, databaseTime(node.writtenAt())),
            resultSet -> List.of(
                    resultSet.getObject("service_id", UUID.class),
                    resultSet.getString("node_type"),
                    resultSet.getString("stable_key")));

    private static final MultiRowUpsert<RelationWrite> RELATION_UPSERT = new MultiRowUpsert<>(
            """
            INSERT INTO architecture_relation (
                id, service_id, source_node_id, target_node_id, relation_type,
                stable_key, attributes, created_at, updated_at
            ) VALUES
                %s
            ON CONFLICT (service_id, relation_type, stable_key)
            DO UPDATE SET
                source_node_id = EXCLUDED.source_node_id,
                target_node_id = EXCLUDED.target_node_id,
                attributes = EXCLUDED.attributes,
                updated_at = EXCLUDED.updated_at
            RETURNING id, service_id, relation_type, stable_key
            """,
            "(:id%1$d, :serviceId%1$d, :sourceId%1$d, :targetId%1$d, :type%1$d,"
                    + " :stableKey%1$d, CAST(:attributes%1$d AS jsonb), :at%1$d, :at%1$d)",
            relation -> List.of(relation.serviceId(), relation.type().name(), relation.stableKey()),
            (parameters, relation, i) -> parameters
                    .addValue("id" + i, relation.id())
                    .addValue("serviceId" + i, relation.serviceId())
                    .addValue("sourceId" + i, relation.sourceNodeId())
                    .addValue("targetId" + i, relation.targetNodeId())
                    .addValue("type" + i, relation.type().name())
                    .addValue("stableKey" + i, relation.stableKey())
                    .addValue("attributes" + i, relation.attributes())
                    .addValue("at" + i, databaseTime(relation.writtenAt())),
            resultSet -> List.of(
                    resultSet.getObject("service_id", UUID.class),
                    resultSet.getString("relation_type"),
                    resultSet.getString("stable_key")));

    private static final String ATTACH_NODE_EVIDENCE_SQL = """
            INSERT INTO architecture_node_evidence (
                service_id, node_id, evidence_id, observed_attributes
            )
            VALUES (
                :serviceId, :nodeId, :evidenceId,
                CAST(:observedAttributes AS jsonb)
            )
            ON CONFLICT (node_id, evidence_id)
            DO UPDATE SET
                observed_attributes = EXCLUDED.observed_attributes
            """;

    private static final String ATTACH_RELATION_EVIDENCE_SQL = """
            INSERT INTO architecture_relation_evidence (
                service_id, relation_id, evidence_id
            )
            VALUES (:serviceId, :relationId, :evidenceId)
            ON CONFLICT (relation_id, evidence_id) DO NOTHING
            """;

    private final JdbcClient jdbc;

    /**
     * Batch writes go through the template directly: {@link JdbcClient} has no batch API, and
     * indexing writes these three statements once per chunk, which is the hot path of a full index.
     */
    private final NamedParameterJdbcTemplate jdbcTemplate;

    JdbcKnowledgeWriter(JdbcClient jdbc, NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public ArchitectureNode upsertNode(ArchitectureNode node) {
        return jdbc.sql("""
                        INSERT INTO architecture_node (
                            id, service_id, node_type, stable_key, display_name,
                            attributes, created_at, updated_at
                        )
                        VALUES (
                            :id, :serviceId, :nodeType, :stableKey, :displayName,
                            CAST(:attributes AS jsonb), :createdAt, :updatedAt
                        )
                        ON CONFLICT (service_id, node_type, stable_key)
                        DO UPDATE SET
                            display_name = EXCLUDED.display_name,
                            attributes = EXCLUDED.attributes,
                            updated_at = EXCLUDED.updated_at
                        RETURNING id, service_id, node_type, stable_key, display_name,
                                  attributes::text AS attributes, created_at, updated_at
                        """)
                .param("id", node.id())
                .param("serviceId", node.serviceId())
                .param("nodeType", node.type().name())
                .param("stableKey", node.stableKey())
                .param("displayName", node.displayName())
                .param("attributes", node.attributesJson())
                .param("createdAt", databaseTime(node.createdAt()))
                .param("updatedAt", databaseTime(node.updatedAt()))
                .query(KnowledgeJdbcMapper.NODE)
                .single();
    }

    @Override
    public ArchitectureRelation upsertRelation(ArchitectureRelation relation) {
        return jdbc.sql("""
                        INSERT INTO architecture_relation (
                            id, service_id, source_node_id, target_node_id, relation_type,
                            stable_key, attributes, created_at, updated_at
                        )
                        VALUES (
                            :id, :serviceId, :sourceNodeId, :targetNodeId, :relationType,
                            :stableKey, CAST(:attributes AS jsonb), :createdAt, :updatedAt
                        )
                        ON CONFLICT (service_id, relation_type, stable_key)
                        DO UPDATE SET
                            source_node_id = EXCLUDED.source_node_id,
                            target_node_id = EXCLUDED.target_node_id,
                            attributes = EXCLUDED.attributes,
                            updated_at = EXCLUDED.updated_at
                        RETURNING id, service_id, source_node_id, target_node_id, relation_type,
                                  stable_key, attributes::text AS attributes, created_at, updated_at
                        """)
                .param("id", relation.id())
                .param("serviceId", relation.serviceId())
                .param("sourceNodeId", relation.sourceNodeId())
                .param("targetNodeId", relation.targetNodeId())
                .param("relationType", relation.type().name())
                .param("stableKey", relation.stableKey())
                .param("attributes", relation.attributesJson())
                .param("createdAt", databaseTime(relation.createdAt()))
                .param("updatedAt", databaseTime(relation.updatedAt()))
                .query(KnowledgeJdbcMapper.RELATION)
                .single();
    }

    @Override
    public Evidence upsertEvidence(Evidence evidence) {
        return jdbc.sql("""
                        INSERT INTO evidence (
                            id, service_id, indexed_file_id, repository_id, file_path,
                            start_line, end_line, commit_sha, analyzer_name, analyzer_version,
                            confidence, fingerprint, retired_at, created_at
                        )
                        VALUES (
                            :id, :serviceId, :indexedFileId, :repositoryId, :filePath,
                            :startLine, :endLine, :commitSha, :analyzerName, :analyzerVersion,
                            :confidence, :fingerprint, :retiredAt, :createdAt
                        )
                        ON CONFLICT (indexed_file_id, fingerprint)
                        DO UPDATE SET
                            start_line = EXCLUDED.start_line,
                            end_line = EXCLUDED.end_line,
                            analyzer_name = EXCLUDED.analyzer_name,
                            analyzer_version = EXCLUDED.analyzer_version,
                            confidence = EXCLUDED.confidence,
                            retired_at = EXCLUDED.retired_at
                        RETURNING id, service_id, indexed_file_id, repository_id, file_path,
                                  start_line, end_line, commit_sha, analyzer_name,
                                  analyzer_version, confidence, fingerprint, retired_at, created_at
                        """)
                .param("id", evidence.id())
                .param("serviceId", evidence.serviceId())
                .param("indexedFileId", evidence.indexedFileId())
                .param("repositoryId", evidence.repositoryId())
                .param("filePath", evidence.filePath())
                .param("startLine", evidence.startLine())
                .param("endLine", evidence.endLine())
                .param("commitSha", evidence.commitSha())
                .param("analyzerName", evidence.analyzerName())
                .param("analyzerVersion", evidence.analyzerVersion())
                .param("confidence", evidence.confidence())
                .param("fingerprint", evidence.fingerprint())
                .param("retiredAt", databaseTime(evidence.retiredAt()))
                .param("createdAt", databaseTime(evidence.createdAt()))
                .query(KnowledgeJdbcMapper.EVIDENCE)
                .single();
    }

    @Override
    public List<UUID> upsertActiveEvidence(List<ActiveEvidenceWrite> evidences) {
        return upsertReturningIds(evidences, EVIDENCE_UPSERT);
    }

    @Override
    public List<UUID> upsertNodes(List<NodeWrite> nodes) {
        return upsertReturningIds(nodes, NODE_UPSERT);
    }

    @Override
    public List<UUID> upsertRelations(List<RelationWrite> relations) {
        return upsertReturningIds(relations, RELATION_UPSERT);
    }

    /**
     * Writes one group as a single statement and answers with the stored id for every input
     * position. A batch cannot carry these: the caller needs the ids back, and pgjdbc turns its
     * insert rewriting off for any statement carrying RETURNING.
     */
    private <T> List<UUID> upsertReturningIds(List<T> rows, MultiRowUpsert<T> upsert) {
        if (rows.isEmpty()) {
            return List.of();
        }

        List<T> pending = distinctBy(rows, upsert.conflictKey(), true);
        Map<Object, UUID> assigned = new HashMap<>();
        for (int from = 0; from < pending.size(); from += UPSERT_PAGE_SIZE) {
            int to = Math.min(from + UPSERT_PAGE_SIZE, pending.size());
            assigned.putAll(upsertPage(pending.subList(from, to), upsert));
        }

        List<UUID> ids = new ArrayList<>(rows.size());
        for (T row : rows) {
            ids.add(assigned.get(upsert.conflictKey().apply(row)));
        }
        return ids;
    }

    private <T> Map<Object, UUID> upsertPage(List<T> page, MultiRowUpsert<T> upsert) {
        StringJoiner valueGroups = new StringJoiner(",\n    ");
        MapSqlParameterSource parameters = new MapSqlParameterSource();
        for (int i = 0; i < page.size(); i++) {
            valueGroups.add(upsert.rowTemplate().formatted(i));
            upsert.binder().bind(parameters, page.get(i), i);
        }

        Map<Object, UUID> assigned = new HashMap<>();
        jdbcTemplate.query(
                upsert.sqlTemplate().formatted(valueGroups),
                parameters,
                resultSet -> {
                    assigned.put(
                            upsert.keyReader().read(resultSet), resultSet.getObject("id", UUID.class));
                });
        return assigned;
    }

    @Override
    public void attachNodeEvidence(
            UUID serviceId,
            UUID nodeId,
            UUID evidenceId,
            String observedAttributes) {
        jdbcTemplate.update(
                ATTACH_NODE_EVIDENCE_SQL,
                nodeEvidenceParameters(
                        serviceId, new NodeEvidenceLink(nodeId, evidenceId, observedAttributes)));
    }

    @Override
    public void attachNodeEvidence(UUID serviceId, List<NodeEvidenceLink> links) {
        if (links.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                ATTACH_NODE_EVIDENCE_SQL,
                parameterBatch(
                        distinctBy(links, link -> List.of(link.nodeId(), link.evidenceId()), true),
                        link -> nodeEvidenceParameters(serviceId, link)));
    }

    @Override
    public void attachRelationEvidence(UUID serviceId, UUID relationId, UUID evidenceId) {
        jdbcTemplate.update(
                ATTACH_RELATION_EVIDENCE_SQL,
                relationEvidenceParameters(serviceId, new RelationEvidenceLink(relationId, evidenceId)));
    }

    @Override
    public void attachRelationEvidence(UUID serviceId, List<RelationEvidenceLink> links) {
        if (links.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                ATTACH_RELATION_EVIDENCE_SQL,
                parameterBatch(
                        distinctBy(links, link -> List.of(link.relationId(), link.evidenceId()), false),
                        link -> relationEvidenceParameters(serviceId, link)));
    }

    @Override
    public void insertChunks(List<CodeChunk> chunks) {
        if (chunks.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_CHUNK_SQL, parameterBatch(chunks, JdbcKnowledgeWriter::chunkParameters));
    }

    @Override
    public CodeChunk upsertChunk(CodeChunk chunk) {
        return jdbc.sql("""
                        INSERT INTO code_chunk (
                            id, service_id, indexed_file_id, stable_key, ordinal,
                            start_line, end_line, content, searchable_text, content_hash,
                            parser_name, parser_version, chunker_version, retired_at,
                            created_at, updated_at
                        )
                        VALUES (
                            :id, :serviceId, :indexedFileId, :stableKey, :ordinal,
                            :startLine, :endLine, :content, :searchableText, :contentHash,
                            :parserName, :parserVersion, :chunkerVersion, :retiredAt,
                            :createdAt, :updatedAt
                        )
                        ON CONFLICT (indexed_file_id, stable_key)
                        DO UPDATE SET
                            ordinal = EXCLUDED.ordinal,
                            start_line = EXCLUDED.start_line,
                            end_line = EXCLUDED.end_line,
                            content = EXCLUDED.content,
                            searchable_text = EXCLUDED.searchable_text,
                            content_hash = EXCLUDED.content_hash,
                            parser_name = EXCLUDED.parser_name,
                            parser_version = EXCLUDED.parser_version,
                            chunker_version = EXCLUDED.chunker_version,
                            retired_at = EXCLUDED.retired_at,
                            updated_at = EXCLUDED.updated_at
                        RETURNING id, service_id, indexed_file_id, stable_key, ordinal,
                                  start_line, end_line, content, searchable_text, content_hash,
                                  parser_name, parser_version, chunker_version, retired_at,
                                  created_at, updated_at
                        """)
                .param("id", chunk.id())
                .param("serviceId", chunk.serviceId())
                .param("indexedFileId", chunk.indexedFileId())
                .param("stableKey", chunk.stableKey())
                .param("ordinal", chunk.ordinal())
                .param("startLine", chunk.startLine())
                .param("endLine", chunk.endLine())
                .param("content", chunk.content())
                .param("searchableText", chunk.searchableText())
                .param("contentHash", chunk.contentHash())
                .param("parserName", chunk.parserName())
                .param("parserVersion", chunk.parserVersion())
                .param("chunkerVersion", chunk.chunkerVersion())
                .param("retiredAt", databaseTime(chunk.retiredAt()))
                .param("createdAt", databaseTime(chunk.createdAt()))
                .param("updatedAt", databaseTime(chunk.updatedAt()))
                .query(KnowledgeJdbcMapper.CHUNK)
                .single();
    }

    @Override
    public void attachChunkEvidence(UUID serviceId, List<ChunkEvidenceLink> links) {
        if (links.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                ATTACH_CHUNK_EVIDENCE_SQL,
                parameterBatch(
                        distinctBy(links, link -> List.of(link.chunkId(), link.evidenceId()), false),
                        link -> chunkEvidenceParameters(serviceId, link)));
    }

    @Override
    public void insertChunkEmbeddings(List<ChunkEmbeddingWrite> embeddings) {
        if (embeddings.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                INSERT_CHUNK_EMBEDDING_SQL,
                parameterBatch(embeddings, JdbcKnowledgeWriter::chunkEmbeddingParameters));
    }

    @Override
    public EmbeddingLifecycle upsertEmbeddingLifecycle(EmbeddingLifecycle embedding) {
        return jdbc.sql("""
                        INSERT INTO chunk_embedding (
                            id, chunk_id, model_identifier, status, source_content_hash,
                            attempt_count, requested_at, ready_at, failed_at, deleted_at,
                            last_error, available_at, created_at, updated_at
                        )
                        VALUES (
                            :id, :chunkId, :modelIdentifier, :status, :sourceContentHash,
                            :attemptCount, :requestedAt, :readyAt, :failedAt, :deletedAt,
                            :lastError, :requestedAt, :createdAt, :updatedAt
                        )
                        ON CONFLICT (chunk_id, model_identifier)
                        DO UPDATE SET
                            status = EXCLUDED.status,
                            source_content_hash = EXCLUDED.source_content_hash,
                            attempt_count = EXCLUDED.attempt_count,
                            requested_at = EXCLUDED.requested_at,
                            ready_at = EXCLUDED.ready_at,
                            failed_at = EXCLUDED.failed_at,
                            deleted_at = EXCLUDED.deleted_at,
                            last_error = EXCLUDED.last_error,
                            available_at = EXCLUDED.available_at,
                            updated_at = EXCLUDED.updated_at
                        RETURNING id, chunk_id, model_identifier, status, source_content_hash,
                                  attempt_count, requested_at, ready_at, failed_at, deleted_at,
                                  last_error, created_at, updated_at
                        """)
                .param("id", embedding.id())
                .param("chunkId", embedding.chunkId())
                .param("modelIdentifier", embedding.modelIdentifier())
                .param("status", embedding.status().name())
                .param("sourceContentHash", embedding.sourceContentHash())
                .param("attemptCount", embedding.attemptCount())
                .param("requestedAt", databaseTime(embedding.requestedAt()))
                .param("readyAt", databaseTime(embedding.readyAt()))
                .param("failedAt", databaseTime(embedding.failedAt()))
                .param("deletedAt", databaseTime(embedding.deletedAt()))
                .param("lastError", embedding.lastError())
                .param("createdAt", databaseTime(embedding.createdAt()))
                .param("updatedAt", databaseTime(embedding.updatedAt()))
                .query(KnowledgeJdbcMapper.EMBEDDING)
                .single();
    }

    @Override
    public boolean transitionEmbedding(
            UUID embeddingId,
            EmbeddingStatus expected,
            EmbeddingStatus next,
            Instant transitionedAt,
            String error,
            String vectorLiteral) {
        int updated = jdbc.sql("""
                        UPDATE chunk_embedding
                        SET status = :next,
                            embedding = CASE
                                WHEN :next = 'READY' THEN CAST(:embedding AS vector)
                                ELSE NULL
                            END,
                            attempt_count = CASE
                                WHEN :next = 'PENDING' THEN attempt_count + 1
                                ELSE attempt_count
                            END,
                            requested_at = CASE
                                WHEN :next = 'PENDING' THEN :at
                                ELSE requested_at
                            END,
                            ready_at = CASE WHEN :next = 'READY' THEN :at ELSE NULL END,
                            failed_at = CASE WHEN :next = 'FAILED' THEN :at ELSE NULL END,
                            deleted_at = CASE WHEN :next = 'DELETED' THEN :at ELSE NULL END,
                            last_error = CASE WHEN :next = 'FAILED' THEN :error ELSE NULL END,
                            updated_at = :at
                        WHERE id = :id
                          AND status = :expected
                          AND EXISTS (
                              SELECT 1
                              FROM code_chunk chunk
                              WHERE chunk.id = chunk_embedding.chunk_id
                                AND chunk.content_hash = chunk_embedding.source_content_hash
                                AND chunk.retired_at IS NULL
                          )
                        """)
                .param("next", next.name())
                .param("embedding", vectorLiteral, Types.VARCHAR)
                .param("at", databaseTime(transitionedAt))
                .param("error", error)
                .param("id", embeddingId)
                .param("expected", expected.name())
                .update();
        return updated == 1;
    }

    @Override
    public void retireKnowledgeForReplacement(UUID indexedFileId, Instant retiredAt) {
        jdbc.sql("DELETE FROM code_chunk WHERE indexed_file_id = :indexedFileId")
                .param("indexedFileId", indexedFileId)
                .update();
        jdbc.sql("""
                        UPDATE evidence
                        SET retired_at = :at
                        WHERE indexed_file_id = :indexedFileId AND retired_at IS NULL
                        """)
                .param("at", databaseTime(retiredAt))
                .param("indexedFileId", indexedFileId)
                .update();
    }

    @Override
    public void retireFileKnowledge(UUID indexedFileId, Instant retiredAt) {
        jdbc.sql("""
                        UPDATE chunk_embedding embedding
                        SET status = 'DELETED',
                            embedding = NULL,
                            deleted_at = :retiredAt,
                            ready_at = NULL,
                            failed_at = NULL,
                            last_error = NULL,
                            claim_token = NULL,
                            claim_at = NULL,
                            updated_at = :retiredAt
                        WHERE embedding.chunk_id IN (
                            SELECT id FROM code_chunk WHERE indexed_file_id = :indexedFileId
                        )
                          AND embedding.status <> 'DELETED'
                        """)
                .param("indexedFileId", indexedFileId)
                .param("retiredAt", databaseTime(retiredAt))
                .update();

        jdbc.sql("""
                        UPDATE evidence
                        SET retired_at = :retiredAt
                        WHERE indexed_file_id = :indexedFileId
                          AND retired_at IS NULL
                        """)
                .param("indexedFileId", indexedFileId)
                .param("retiredAt", databaseTime(retiredAt))
                .update();

        jdbc.sql("""
                        UPDATE code_chunk
                        SET retired_at = :retiredAt, updated_at = :retiredAt
                        WHERE indexed_file_id = :indexedFileId
                          AND retired_at IS NULL
                        """)
                .param("indexedFileId", indexedFileId)
                .param("retiredAt", databaseTime(retiredAt))
                .update();

        int files = jdbc.sql("""
                        UPDATE indexed_file
                        SET status = 'RETIRED',
                            retired_at = :retiredAt,
                            updated_at = :retiredAt
                        WHERE id = :indexedFileId
                          AND retired_at IS NULL
                        """)
                .param("indexedFileId", indexedFileId)
                .param("retiredAt", databaseTime(retiredAt))
                .update();

        if (files != 1) {
            throw new IllegalStateException("active indexed file not found: " + indexedFileId);
        }
    }

    @Override
    public void removeUnsupportedFacts(UUID serviceId) {
        jdbc.sql("""
                        DELETE FROM architecture_relation relation
                        WHERE relation.service_id = :serviceId
                          AND NOT EXISTS (
                              SELECT 1
                              FROM architecture_relation_evidence link
                              JOIN evidence e ON e.id = link.evidence_id
                              WHERE link.relation_id = relation.id AND e.retired_at IS NULL
                          )
                        """)
                .param("serviceId", serviceId)
                .update();
        jdbc.sql("""
                        DELETE FROM architecture_node node
                        WHERE node.service_id = :serviceId
                          AND NOT EXISTS (
                              SELECT 1
                              FROM architecture_node_evidence link
                              JOIN evidence e ON e.id = link.evidence_id
                              WHERE link.node_id = node.id AND e.retired_at IS NULL
                          )
                          AND NOT EXISTS (
                              SELECT 1 FROM architecture_relation relation
                              WHERE relation.source_node_id = node.id OR relation.target_node_id = node.id
                          )
                        """)
                .param("serviceId", serviceId)
                .update();
    }

    /**
     * Drops rows repeating a conflict key. {@code reWriteBatchedInserts} folds a batch into one
     * multi-row insert, and Postgres refuses a statement whose {@code ON CONFLICT DO UPDATE}
     * would touch the same row twice, so a repeat that was harmless statement by statement would
     * fail the whole write once the driver merges it.
     *
     * @param lastWins {@code true} for {@code DO UPDATE}, where the last row used to overwrite
     *     the earlier ones; {@code false} for {@code DO NOTHING}, where the first row landed.
     */
    private static <T> List<T> distinctBy(
            List<T> rows, Function<T, Object> key, boolean lastWins) {
        Map<Object, T> distinct = new LinkedHashMap<>();
        for (T row : rows) {
            if (lastWins) {
                distinct.put(key.apply(row), row);
            } else {
                distinct.putIfAbsent(key.apply(row), row);
            }
        }
        return List.copyOf(distinct.values());
    }

    private static <T> SqlParameterSource[] parameterBatch(
            List<T> rows, Function<T, SqlParameterSource> mapper) {
        SqlParameterSource[] batch = new SqlParameterSource[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            batch[i] = mapper.apply(rows.get(i));
        }
        return batch;
    }

    private static SqlParameterSource chunkParameters(CodeChunk chunk) {
        return new MapSqlParameterSource()
                .addValue("id", chunk.id())
                .addValue("serviceId", chunk.serviceId())
                .addValue("indexedFileId", chunk.indexedFileId())
                .addValue("stableKey", chunk.stableKey())
                .addValue("ordinal", chunk.ordinal())
                .addValue("startLine", chunk.startLine())
                .addValue("endLine", chunk.endLine())
                .addValue("content", chunk.content(), Types.VARCHAR)
                .addValue("searchableText", chunk.searchableText())
                .addValue("contentHash", chunk.contentHash())
                .addValue("parserName", chunk.parserName())
                .addValue("parserVersion", chunk.parserVersion())
                .addValue("chunkerVersion", chunk.chunkerVersion())
                .addValue("at", databaseTime(chunk.createdAt()));
    }

    private static SqlParameterSource nodeEvidenceParameters(UUID serviceId, NodeEvidenceLink link) {
        return new MapSqlParameterSource()
                .addValue("serviceId", serviceId)
                .addValue("nodeId", link.nodeId())
                .addValue("evidenceId", link.evidenceId())
                .addValue("observedAttributes", link.observedAttributes());
    }

    private static SqlParameterSource relationEvidenceParameters(
            UUID serviceId, RelationEvidenceLink link) {
        return new MapSqlParameterSource()
                .addValue("serviceId", serviceId)
                .addValue("relationId", link.relationId())
                .addValue("evidenceId", link.evidenceId());
    }

    private static SqlParameterSource chunkEvidenceParameters(UUID serviceId, ChunkEvidenceLink link) {
        return new MapSqlParameterSource()
                .addValue("serviceId", serviceId)
                .addValue("chunkId", link.chunkId())
                .addValue("evidenceId", link.evidenceId());
    }

    private static SqlParameterSource chunkEmbeddingParameters(ChunkEmbeddingWrite embedding) {
        return new MapSqlParameterSource()
                .addValue("id", embedding.id())
                .addValue("chunkId", embedding.chunkId())
                .addValue("modelIdentifier", embedding.modelIdentifier())
                .addValue("status", embedding.status().name())
                .addValue("contentHash", embedding.sourceContentHash())
                .addValue(
                        "readyAt",
                        databaseTime(embedding.readyAt()),
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("embedding", embedding.vectorLiteral(), Types.VARCHAR)
                .addValue("at", databaseTime(embedding.writtenAt()));
    }

    /**
     * The parts of a multi-row upsert that differ per table: the statement with a {@code %s} where
     * its value groups go, the template for one group, how to read a row's conflict key on the way
     * in and on the way back out, and how to bind one row.
     */
    private record MultiRowUpsert<T>(
            String sqlTemplate,
            String rowTemplate,
            Function<T, Object> conflictKey,
            RowBinder<T> binder,
            KeyReader keyReader) {}

    @FunctionalInterface
    private interface RowBinder<T> {
        void bind(MapSqlParameterSource parameters, T row, int index);
    }

    @FunctionalInterface
    private interface KeyReader {
        Object read(ResultSet resultSet) throws SQLException;
    }

    private static OffsetDateTime databaseTime(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }
}
