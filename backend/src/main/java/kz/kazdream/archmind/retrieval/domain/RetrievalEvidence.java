package kz.kazdream.archmind.retrieval.domain;

import java.util.UUID;
import kz.kazdream.archmind.source.domain.SourceProvider;

public record RetrievalEvidence(
        UUID evidenceId,
        UUID repositoryId,
        String repository,
        SourceProvider provider,
        String repositoryUrl,
        String filePath,
        int startLine,
        int endLine,
        String commitSha,
        String analyzer,
        double confidence) {

    public RetrievalEvidence {
        if (evidenceId == null || repositoryId == null
                || repository == null || repository.isBlank()
                || provider == null
                || repositoryUrl == null || repositoryUrl.isBlank()
                || filePath == null || filePath.isBlank()
                || startLine < 1 || endLine < startLine
                || commitSha == null || !commitSha.matches("[0-9a-f]{40}([0-9a-f]{24})?")
                || analyzer == null || analyzer.isBlank()
                || confidence < 0 || confidence > 1) {
            throw new IllegalArgumentException("retrieval evidence is invalid");
        }
    }

    public String identity() {
        return evidenceId.toString();
    }
}
