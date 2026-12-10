package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToDoubleFunction;
import kz.kazdream.archmind.infrastructure.persistence.PgVectorCodec;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Searches indexed code chunks lexically and by embedding distance. Both queries only see chunks
 * whose embedding is ready for the approved model and still matches the stored content hash.
 */
@Component
final class ChunkRetrievalQueries {

    private static final double LEXICAL_RANK_SATURATION = 0.1;

    private static final RowMapper<ChunkRow> CHUNK_MAPPER =
            (rs, row) -> new ChunkRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject("service_id", UUID.class),
                    rs.getObject("repository_id", UUID.class),
                    rs.getString("path"),
                    rs.getString("commit_sha"),
                    rs.getInt("start_line"),
                    rs.getInt("end_line"),
                    rs.getString("content"),
                    rs.getDouble("rank"));

    private final JdbcClient jdbc;
    private final RetrievalEvidenceLoader evidenceLoader;

    ChunkRetrievalQueries(JdbcClient jdbc, RetrievalEvidenceLoader evidenceLoader) {
        this.jdbc = jdbc;
        this.evidenceLoader = evidenceLoader;
    }

    List<RetrievalCandidate> searchText(String query, Set<UUID> serviceIds, int limit) {
        List<ChunkRow> rows = jdbc.sql("""
                        SELECT chunk.id,
                               chunk.service_id,
                               file.repository_id,
                               file.path,
                               file.commit_sha,
                               chunk.start_line,
                               chunk.end_line,
                               COALESCE(chunk.content, chunk.searchable_text) AS content,
                               ts_rank(chunk.search_vector, websearch_to_tsquery('simple', :searchQuery)) AS rank
                        FROM active_code_chunk chunk
                        JOIN indexed_file file ON file.id = chunk.indexed_file_id
                        JOIN registered_service service ON service.id = chunk.service_id
                        JOIN service_catalog_entry catalog ON catalog.service_id = chunk.service_id
                        JOIN chunk_embedding embedding
                          ON embedding.chunk_id = chunk.id
                         AND embedding.model_identifier = :modelIdentifier
                         AND embedding.status = 'READY'
                         AND embedding.source_content_hash = chunk.content_hash
                        WHERE chunk.service_id IN (:serviceIds)
                          AND service.status = 'ACTIVE'
                          AND catalog.last_indexing_status = 'SUCCEEDED'
                          AND chunk.search_vector @@ websearch_to_tsquery('simple', :searchQuery)
                        ORDER BY rank DESC, chunk.service_id, file.path, chunk.ordinal
                        LIMIT :limit
                        """)
                .param("serviceIds", serviceIds)
                .param("searchQuery", RetrievalSearchQuery.of(query))
                .param("modelIdentifier", EmbeddingProperties.APPROVED_MODEL)
                .param("limit", limit)
                .query(CHUNK_MAPPER)
                .list();
        return candidates(
                rows,
                RetrievalResultType.TEXT_MATCH,
                row -> row.rank() / (row.rank() + LEXICAL_RANK_SATURATION));
    }

    List<RetrievalCandidate> searchSemantic(float[] queryVector, Set<UUID> serviceIds, int limit) {
        if (queryVector == null
                || queryVector.length != EmbeddingProperties.APPROVED_DIMENSIONS) {
            throw new IllegalArgumentException("query vector must contain exactly 768 values");
        }
        String vector = PgVectorCodec.toCosineLiteral(queryVector);
        List<ChunkRow> rows = jdbc.sql("""
                        SELECT chunk.id,
                               chunk.service_id,
                               file.repository_id,
                               file.path,
                               file.commit_sha,
                               chunk.start_line,
                               chunk.end_line,
                               COALESCE(chunk.content, chunk.searchable_text) AS content,
                               1 - (embedding.embedding <=> CAST(:queryVector AS vector)) AS rank
                        FROM chunk_embedding embedding
                        JOIN active_code_chunk chunk ON chunk.id = embedding.chunk_id
                        JOIN indexed_file file ON file.id = chunk.indexed_file_id
                        JOIN registered_service service ON service.id = chunk.service_id
                        JOIN service_catalog_entry catalog ON catalog.service_id = chunk.service_id
                        WHERE chunk.service_id IN (:serviceIds)
                          AND service.status = 'ACTIVE'
                          AND catalog.last_indexing_status = 'SUCCEEDED'
                          AND embedding.model_identifier = :modelIdentifier
                          AND embedding.status = 'READY'
                          AND embedding.source_content_hash = chunk.content_hash
                        ORDER BY embedding.embedding <=> CAST(:queryVector AS vector),
                                 chunk.service_id, file.path, chunk.ordinal
                        LIMIT :limit
                        """)
                .param("serviceIds", serviceIds)
                .param("queryVector", vector)
                .param("modelIdentifier", EmbeddingProperties.APPROVED_MODEL)
                .param("limit", limit)
                .query(CHUNK_MAPPER)
                .list();
        return candidates(rows, RetrievalResultType.SEMANTIC_MATCH, ChunkRow::rank);
    }

    private List<RetrievalCandidate> candidates(
            List<ChunkRow> rows, RetrievalResultType type, ToDoubleFunction<ChunkRow> score) {
        Map<UUID, List<RetrievalEvidence>> evidence = evidenceLoader.forChunks(
                rows.stream().map(ChunkRow::id).toList());
        return rows.stream()
                .map(row -> candidate(
                        row,
                        type,
                        score.applyAsDouble(row),
                        evidence.getOrDefault(row.id(), List.of())))
                .toList();
    }

    private static RetrievalCandidate candidate(
            ChunkRow row,
            RetrievalResultType type,
            double score,
            List<RetrievalEvidence> evidence) {
        return new RetrievalCandidate(
                "chunk:" + row.id(),
                row.serviceId(),
                type,
                score,
                row.path() + ":" + row.startLine(),
                row.content(),
                evidence);
    }

    private record ChunkRow(
            UUID id,
            UUID serviceId,
            UUID repositoryId,
            String path,
            String commitSha,
            int startLine,
            int endLine,
            String content,
            double rank) {}
}
