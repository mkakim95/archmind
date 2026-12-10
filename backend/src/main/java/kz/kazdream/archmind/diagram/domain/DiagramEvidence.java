package kz.kazdream.archmind.diagram.domain;

import java.util.UUID;

public record DiagramEvidence(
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
