package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.application.StructuredFactIntent;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads retrieval candidates from the knowledge store. Each retrieval strategy owns its own query,
 * scoring, and candidate shape; all of them share one batched evidence loader so provenance stays
 * attached to every candidate.
 */
@Repository
@Transactional(readOnly = true)
public class JdbcRetrievalQueryAdapter implements RetrievalQueryPort {

    private final RelationRetrievalQueries relations;
    private final NodeRetrievalQueries nodes;
    private final ChunkRetrievalQueries chunks;

    public JdbcRetrievalQueryAdapter(JdbcClient jdbc) {
        RetrievalEvidenceLoader evidenceLoader = new RetrievalEvidenceLoader(jdbc);
        this.relations = new RelationRetrievalQueries(jdbc, evidenceLoader);
        this.nodes = new NodeRetrievalQueries(jdbc, evidenceLoader);
        this.chunks = new ChunkRetrievalQueries(jdbc, evidenceLoader);
    }

    @Autowired
    JdbcRetrievalQueryAdapter(
            RelationRetrievalQueries relations,
            NodeRetrievalQueries nodes,
            ChunkRetrievalQueries chunks) {
        this.relations = relations;
        this.nodes = nodes;
        this.chunks = chunks;
    }

    @Override
    public List<RetrievalCandidate> findExactFacts(
            StructuredFactIntent intent, Set<UUID> serviceIds, int limit) {
        if (intent.kind() == StructuredFactIntent.Kind.MESSAGE_OPERATION) {
            return nodes.findMessageOperations(intent, serviceIds, limit);
        }
        return relations.findExactFacts(intent, serviceIds, limit);
    }

    @Override
    public List<RetrievalCandidate> findRelations(String query, Set<UUID> serviceIds, int limit) {
        return relations.findRelations(query, serviceIds, limit);
    }

    @Override
    public List<RetrievalCandidate> findNodes(String query, Set<UUID> serviceIds, int limit) {
        return nodes.findNodes(query, serviceIds, limit);
    }

    @Override
    public List<RetrievalCandidate> searchText(String query, Set<UUID> serviceIds, int limit) {
        return chunks.searchText(query, serviceIds, limit);
    }

    @Override
    public List<RetrievalCandidate> searchSemantic(
            float[] queryVector, Set<UUID> serviceIds, int limit) {
        return chunks.searchSemantic(queryVector, serviceIds, limit);
    }
}
