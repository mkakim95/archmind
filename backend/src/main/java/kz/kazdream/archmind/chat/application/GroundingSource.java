package kz.kazdream.archmind.chat.application;

import java.util.UUID;

public record GroundingSource(
        String evidenceId,
        UUID repositoryId,
        String repository,
        String filePath,
        int startLine,
        int endLine,
        String commitSha,
        String analyzer,
        double confidence) {}
