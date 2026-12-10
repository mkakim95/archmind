package kz.kazdream.archmind.knowledge.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record Evidence(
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
        BigDecimal confidence,
        String fingerprint,
        Instant retiredAt,
        Instant createdAt) {

    public Evidence {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(serviceId, "serviceId");
        Objects.requireNonNull(indexedFileId, "indexedFileId");
        Objects.requireNonNull(repositoryId, "repositoryId");
        filePath = DomainValidation.requiredText(filePath, "filePath");
        if (startLine < 1 || endLine < startLine) {
            throw new IllegalArgumentException("line range must start at 1 and end at or after start");
        }
        commitSha = DomainValidation.gitSha(commitSha);
        analyzerName = DomainValidation.requiredText(analyzerName, "analyzerName");
        analyzerVersion = DomainValidation.requiredText(analyzerVersion, "analyzerVersion");
        Objects.requireNonNull(confidence, "confidence");
        if (confidence.compareTo(BigDecimal.ZERO) < 0
                || confidence.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("confidence must be between 0 and 1");
        }
        fingerprint = DomainValidation.sha256(fingerprint, "fingerprint");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
