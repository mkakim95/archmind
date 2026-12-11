package kz.kazdream.archmind.retrieval.application.port.out;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.application.StructuredFactIntent;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import kz.kazdream.archmind.retrieval.domain.RetrievedRelation;

public interface RetrievalQueryPort {

    List<RetrievalCandidate> findExactFacts(
            StructuredFactIntent intent, Set<UUID> serviceIds, int limit);

    List<RetrievalCandidate> findRelations(String query, Set<UUID> serviceIds, int limit);

    List<RetrievalCandidate> findNodes(String query, Set<UUID> serviceIds, int limit);

    List<RetrievalCandidate> searchText(String query, Set<UUID> serviceIds, int limit);

    List<RetrievalCandidate> searchSemantic(float[] queryVector, Set<UUID> serviceIds, int limit);

    record RetrievalCandidate(
            String key,
            UUID serviceId,
            RetrievalResultType type,
            double rawScore,
            String title,
            String content,
            List<RetrievalEvidence> evidence,
            RetrievedRelation relation,
            boolean requiresCompleteEvidence) {

        public RetrievalCandidate(String key, UUID serviceId, RetrievalResultType type, double rawScore,
                String title, String content, List<RetrievalEvidence> evidence, RetrievedRelation relation) {
            this(key, serviceId, type, rawScore, title, content, evidence, relation, false);
        }

        public RetrievalCandidate {
            evidence = List.copyOf(evidence);
        }

        public RetrievalCandidate(
                String key,
                UUID serviceId,
                RetrievalResultType type,
                double rawScore,
                String title,
                String content,
                List<RetrievalEvidence> evidence) {
            this(key, serviceId, type, rawScore, title, content, evidence, null);
        }
    }
}
