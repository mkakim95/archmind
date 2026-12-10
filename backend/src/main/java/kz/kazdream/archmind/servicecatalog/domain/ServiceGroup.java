package kz.kazdream.archmind.servicecatalog.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An operator-defined folder in the catalog listing.
 *
 * <p>Groups nest through {@code parentId} and keep a materialized {@code path} of
 * slugs so listings can be ordered and named uniquely without a recursive query.
 * A group describes how an operator wants services listed; it never carries
 * repository, provider, or business meaning.
 */
public record ServiceGroup(
        UUID id,
        UUID parentId,
        String name,
        String slug,
        String path,
        int depth,
        Instant createdAt,
        Instant updatedAt) {

    /** Number of nesting levels a group tree may use, root included. */
    public static final int MAX_DEPTH = 10;

    public static final String PATH_SEPARATOR = "/";

    public ServiceGroup {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(slug, "slug must not be null");
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (depth < 0 || depth >= MAX_DEPTH) {
            throw invalidHierarchy("A group may not nest deeper than " + MAX_DEPTH + " levels");
        }
        if ((parentId == null) != (depth == 0)) {
            throw invalidHierarchy("Only a top-level group may omit its parent");
        }
    }

    public static ServiceGroup create(String name, ServiceGroup parent, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        String normalizedName = CatalogNormalization.groupName(name);
        String slug = CatalogNormalization.groupSlug(normalizedName);
        return new ServiceGroup(
                UUID.randomUUID(),
                parent == null ? null : parent.id(),
                normalizedName,
                slug,
                childPath(parent, slug),
                childDepth(parent),
                now,
                now);
    }

    /** Renames the group and, when {@code parent} differs, moves it under that parent. */
    public ServiceGroup reconfigure(String name, ServiceGroup parent, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        String normalizedName = CatalogNormalization.groupName(name);
        String newSlug = CatalogNormalization.groupSlug(normalizedName);
        if (parent != null && (parent.id().equals(id) || parent.isInside(this))) {
            throw invalidHierarchy("A group cannot be moved into itself or one of its subgroups");
        }
        return new ServiceGroup(
                id,
                parent == null ? null : parent.id(),
                normalizedName,
                newSlug,
                childPath(parent, newSlug),
                childDepth(parent),
                createdAt,
                now);
    }

    /** Whether this group is {@code ancestor} itself or nested below it. */
    public boolean isInside(ServiceGroup ancestor) {
        Objects.requireNonNull(ancestor, "ancestor must not be null");
        return path.equals(ancestor.path()) || path.startsWith(ancestor.path() + PATH_SEPARATOR);
    }

    /** Levels of nesting the deepest subgroup adds below this group. */
    public int subtreeHeight(int deepestDescendantDepth) {
        return Math.max(0, deepestDescendantDepth - depth);
    }

    public boolean moved(ServiceGroup previous) {
        return !Objects.equals(previous.parentId(), parentId) || !previous.path().equals(path);
    }

    private static String childPath(ServiceGroup parent, String slug) {
        return parent == null ? slug : parent.path() + PATH_SEPARATOR + slug;
    }

    private static int childDepth(ServiceGroup parent) {
        int depth = parent == null ? 0 : parent.depth() + 1;
        if (depth >= MAX_DEPTH) {
            throw invalidHierarchy("A group may not nest deeper than " + MAX_DEPTH + " levels");
        }
        return depth;
    }

    private static CatalogValidationException invalidHierarchy(String message) {
        return new CatalogValidationException("INVALID_GROUP_HIERARCHY", message);
    }
}
