package kz.kazdream.archmind.servicecatalog.application;

import java.util.UUID;

/**
 * @param parentGroupId the group this group nests under, or {@code null} for a
 *     top-level group
 */
public record SaveGroupCommand(String name, UUID parentGroupId) {}
