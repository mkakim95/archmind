package kz.kazdream.archmind.servicecatalog.application;

import java.time.Instant;
import java.util.UUID;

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
        String architectureProjectionStatus,
        String architectureProjectionCommit,
        Instant updatedAt) {

    public ServiceIndexingStatusView(
            UUID serviceId,
            boolean active,
            boolean automaticIndexingAvailable,
            String language,
            String framework,
            String frameworkVersion,
            String buildTool,
            String lastIndexedCommit,
            String lastIndexingStatus,
            Instant updatedAt) {
        this(
                serviceId,
                active,
                automaticIndexingAvailable,
                language,
                framework,
                frameworkVersion,
                buildTool,
                lastIndexedCommit,
                lastIndexingStatus,
                null,
                null,
                updatedAt);
    }

    public ServiceIndexingStatusView(
            UUID serviceId,
            boolean active,
            boolean automaticIndexingAvailable,
            String lastIndexedCommit,
            String lastIndexingStatus,
            Instant updatedAt) {
        this(
                serviceId,
                active,
                automaticIndexingAvailable,
                null,
                null,
                null,
                null,
                lastIndexedCommit,
                lastIndexingStatus,
                null,
                null,
                updatedAt);
    }
}
