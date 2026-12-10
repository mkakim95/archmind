package kz.kazdream.archmind.chat.domain;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;

/** Snapshot of the refusal decision and scoped observations at the time of the turn. */
public record RefusalDiagnostics(
        Reason reason, int selectedServiceCount, double minimumConfidence,
        List<IndexingIssue> indexingIssues, List<Observation> observations) {

    public RefusalDiagnostics {
        indexingIssues = List.copyOf(indexingIssues);
        observations = List.copyOf(observations);
    }

    public enum Reason { NO_MATCHING_EVIDENCE, LOW_CONFIDENCE, PATH_UNVERIFIED, PROJECTION_UNAVAILABLE, ANSWER_UNVERIFIED }

    public enum Kind { LOW_CONFIDENCE, DYNAMIC_TARGET, UNSUPPORTED }

    public record IndexingIssue(UUID serviceId, String name, IndexingStatus status) {}

    public record Observation(Kind kind, String label, ChatEvidence source) {}
}
