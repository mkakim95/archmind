package kz.kazdream.archmind.chat.application.port.out;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.chat.domain.RefusalDiagnostics.IndexingIssue;
import kz.kazdream.archmind.chat.domain.RefusalDiagnostics.Kind;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;

public interface RefusalContextLookup {
    List<IndexingIssue> indexingIssues(Set<UUID> serviceIds);

    List<Candidate> analyzerObservations(Set<UUID> serviceIds, int limit);

    record Candidate(Kind kind, String label, RetrievalEvidence source) {}
}
