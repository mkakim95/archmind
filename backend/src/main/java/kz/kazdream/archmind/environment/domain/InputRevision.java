package kz.kazdream.archmind.environment.domain;

import java.util.UUID;

public record InputRevision(UUID repositoryId, UUID branchId, String commitSha, long generation) {}
