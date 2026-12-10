package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Deletes canonical resources that no interaction references any more.
 *
 * <p>The table is shared by every service, so a sweep locks its candidates with
 * {@code FOR UPDATE SKIP LOCKED} first. A publication upserts a resource before
 * it inserts the interaction that references it, and both happen in one
 * transaction, so a resource another publication is about to reference stays
 * locked for the rest of that publication and is skipped here instead of being
 * deleted from under its interaction insert.
 */
@Component
class CanonicalResourceOrphanCleaner {

    private static final int CHUNK_SIZE = 1_000;

    private static final String DELETE_ORPHANS_SQL = """
            DELETE FROM canonical_architecture_resource resource
            WHERE resource.id IN (
                SELECT candidate.id
                FROM canonical_architecture_resource candidate
                WHERE %s
                FOR UPDATE SKIP LOCKED
            )
              AND NOT EXISTS (
                  SELECT 1
                  FROM service_resource_interaction interaction
                  WHERE interaction.resource_id = resource.id
              )
            """;

    private final JdbcClient jdbc;

    CanonicalResourceOrphanCleaner(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Sweeps only the resources a single publication stopped referencing, so
     * publications of unrelated services do not scan or lock each other's rows.
     */
    int deleteReleased(Collection<UUID> releasedResourceIds) {
        List<UUID> candidates = new ArrayList<>(new LinkedHashSet<>(releasedResourceIds));
        int deleted = 0;
        for (int start = 0; start < candidates.size(); start += CHUNK_SIZE) {
            List<UUID> chunk =
                    candidates.subList(start, Math.min(start + CHUNK_SIZE, candidates.size()));
            deleted += jdbc.sql(DELETE_ORPHANS_SQL.formatted("candidate.id IN (:releasedIds)"))
                    .param("releasedIds", chunk)
                    .update();
        }
        return deleted;
    }

    /**
     * Sweeps the whole table for resources released outside a publication, such
     * as by a service deletion cascading its interactions away. Belongs to
     * startup maintenance, not to the publication path.
     */
    int deleteAllOrphans() {
        return jdbc.sql(DELETE_ORPHANS_SQL.formatted("TRUE")).update();
    }
}
