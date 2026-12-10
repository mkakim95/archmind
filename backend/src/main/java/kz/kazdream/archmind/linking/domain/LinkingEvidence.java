package kz.kazdream.archmind.linking.domain;

import java.util.UUID;

public record LinkingEvidence(
        UUID id,
        UUID serviceId,
        UUID repositoryId,
        String repositoryName,
        String provider,
        String repositoryUrl,
        String filePath,
        int startLine,
        int endLine,
        String commitSha,
        String analyzerName,
        String analyzerVersion,
        double confidence) {}
