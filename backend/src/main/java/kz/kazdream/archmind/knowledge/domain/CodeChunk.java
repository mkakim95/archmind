package kz.kazdream.archmind.knowledge.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record CodeChunk(
        UUID id,
        UUID serviceId,
        UUID indexedFileId,
        String stableKey,
        int ordinal,
        int startLine,
        int endLine,
        String content,
        String searchableText,
        String contentHash,
        String parserName,
        String parserVersion,
        String chunkerVersion,
        Instant retiredAt,
        Instant createdAt,
        Instant updatedAt) {

    public CodeChunk {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(serviceId, "serviceId");
        Objects.requireNonNull(indexedFileId, "indexedFileId");
        stableKey = DomainValidation.requiredText(stableKey, "stableKey");
        if (ordinal < 0) {
            throw new IllegalArgumentException("ordinal must not be negative");
        }
        if (startLine < 1 || endLine < startLine) {
            throw new IllegalArgumentException("line range must start at 1 and end at or after start");
        }
        searchableText = DomainValidation.requiredText(searchableText, "searchableText");
        contentHash = DomainValidation.sha256(contentHash, "contentHash");
        parserName = DomainValidation.requiredText(parserName, "parserName");
        parserVersion = DomainValidation.requiredText(parserVersion, "parserVersion");
        chunkerVersion = DomainValidation.requiredText(chunkerVersion, "chunkerVersion");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
