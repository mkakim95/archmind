package kz.kazdream.archmind.servicecatalog.application;

import java.time.Instant;
import java.util.UUID;

/**
 * @param serviceCount services assigned directly to this group, excluding the
 *     services of its subgroups
 */
public record ServiceGroupView(
        UUID id,
        UUID parentGroupId,
        String name,
        String slug,
        String path,
        int depth,
        int serviceCount,
        Instant createdAt,
        Instant updatedAt) {}
