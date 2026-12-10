package kz.kazdream.archmind.chat.domain;

import java.util.UUID;

public record ChatEvidence(
        UUID id,
        UUID repositoryId,
        String repository,
        String filePath,
        int startLine,
        int endLine,
        String commitSha,
        String analyzer,
        double confidence,
        String url) {}
