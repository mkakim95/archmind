package kz.kazdream.archmind.servicecatalog.application;

import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore;

public record ServiceIndexingStatusView(
        UUID serviceId,
        boolean active,
        boolean automaticIndexingAvailable,
        String language,
        String framework,
        String frameworkVersion,
        String buildTool,
        String lastIndexedCommit,
        String lastIndexingStatus,
        String latestAttemptStatus,
        String latestAttemptCommit,
        String architectureProjectionStatus,
        String architectureProjectionCommit,
        EmbeddingCoverageStore.Coverage embeddingCoverage,
        Instant updatedAt) {}
