package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.CatalogConflictException;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceGroupRepository;
import kz.kazdream.archmind.servicecatalog.domain.ServiceGroup;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcServiceGroupRepository implements ServiceGroupRepository {

    private static final String SELECT_GROUP = """
            SELECT id,
                   parent_group_id,
                   name,
                   slug,
                   path,
                   depth,
                   created_at,
                   updated_at
            FROM service_group
            """;

    private static final RowMapper<ServiceGroup> GROUP_MAPPER = JdbcServiceGroupRepository::mapGroup;

    private final JdbcClient jdbc;

    public JdbcServiceGroupRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ServiceGroup create(ServiceGroup group) {
        try {
            jdbc.sql("""
                            INSERT INTO service_group (
                                id, parent_group_id, name, slug, path, depth, created_at, updated_at
                            ) VALUES (
                                :id, :parentId, :name, :slug, :path, :depth, :createdAt, :updatedAt
                            )
                            """)
                    .param("id", group.id())
                    .param("parentId", group.parentId(), Types.OTHER)
                    .param("name", group.name())
                    .param("slug", group.slug())
                    .param("path", group.path())
                    .param("depth", group.depth())
                    .param("createdAt", databaseTime(group.createdAt()))
                    .param("updatedAt", databaseTime(group.updatedAt()))
                    .update();
        } catch (DuplicateKeyException exception) {
            throw duplicateName();
        }
        return findById(group.id()).orElseThrow();
    }

    @Override
    public ServiceGroup update(ServiceGroup previous, ServiceGroup group) {
        try {
            jdbc.sql("""
                            UPDATE service_group
                            SET parent_group_id = :parentId,
                                name = :name,
                                slug = :slug,
                                path = :path,
                                depth = :depth,
                                updated_at = :updatedAt
                            WHERE id = :id
                            """)
                    .param("parentId", group.parentId(), Types.OTHER)
                    .param("name", group.name())
                    .param("slug", group.slug())
                    .param("path", group.path())
                    .param("depth", group.depth())
                    .param("updatedAt", databaseTime(group.updatedAt()))
                    .param("id", group.id())
                    .update();

            if (group.moved(previous)) {
                // The subtree keeps its own slugs and only exchanges the moved
                // prefix, so descendants stay valid without a recursive walk.
                jdbc.sql("""
                                UPDATE service_group
                                SET path = :newPath || substring(path FROM :prefixLength),
                                    depth = depth + :depthDelta,
                                    updated_at = :updatedAt
                                WHERE starts_with(path, :oldPathPrefix)
                                """)
                        .param("newPath", group.path())
                        .param("prefixLength", previous.path().length() + 1)
                        .param("depthDelta", group.depth() - previous.depth())
                        .param("updatedAt", databaseTime(group.updatedAt()))
                        .param("oldPathPrefix", previous.path() + ServiceGroup.PATH_SEPARATOR)
                        .update();
            }
        } catch (DuplicateKeyException exception) {
            throw duplicateName();
        }
        return findById(group.id()).orElseThrow();
    }

    @Override
    public void delete(UUID groupId) {
        jdbc.sql("DELETE FROM service_group WHERE id = :id").param("id", groupId).update();
    }

    @Override
    public Optional<ServiceGroup> findById(UUID groupId) {
        return jdbc.sql(SELECT_GROUP + " WHERE id = :id")
                .param("id", groupId)
                .query(GROUP_MAPPER)
                .optional();
    }

    @Override
    public List<ServiceGroup> findAll() {
        return jdbc.sql(SELECT_GROUP + " ORDER BY path").query(GROUP_MAPPER).list();
    }

    @Override
    public boolean existsByPath(String path, UUID excludedGroupId) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM service_group
                            WHERE path = :path
                              AND (CAST(:excludedGroupId AS uuid) IS NULL OR id <> :excludedGroupId)
                        )
                        """)
                .param("path", path)
                .param("excludedGroupId", excludedGroupId, Types.OTHER)
                .query(Boolean.class)
                .single();
    }

    @Override
    public boolean hasSubgroups(UUID groupId) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM service_group WHERE parent_group_id = :groupId
                        )
                        """)
                .param("groupId", groupId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public Map<UUID, Integer> countServicesByGroup() {
        Map<UUID, Integer> counts = new HashMap<>();
        jdbc.sql("""
                        SELECT group_id, COUNT(*) AS service_count
                        FROM service_catalog_entry
                        WHERE group_id IS NOT NULL
                        GROUP BY group_id
                        """)
                .query((ResultSet resultSet, int rowNumber) -> counts.put(
                        resultSet.getObject("group_id", UUID.class), resultSet.getInt("service_count")))
                .list();
        return Map.copyOf(counts);
    }

    @Override
    public int deepestDescendantDepth(UUID groupId) {
        return jdbc.sql("""
                        SELECT COALESCE(MAX(descendant.depth), root.depth) AS deepest_depth
                        FROM service_group root
                        LEFT JOIN service_group descendant
                          ON starts_with(descendant.path, root.path || '/')
                        WHERE root.id = :groupId
                        GROUP BY root.depth
                        """)
                .param("groupId", groupId)
                .query(Integer.class)
                .single();
    }

    private static ServiceGroup mapGroup(ResultSet resultSet, int rowNumber) throws SQLException {
        return new ServiceGroup(
                resultSet.getObject("id", UUID.class),
                resultSet.getObject("parent_group_id", UUID.class),
                resultSet.getString("name"),
                resultSet.getString("slug"),
                resultSet.getString("path"),
                resultSet.getInt("depth"),
                resultSet.getObject("created_at", OffsetDateTime.class).toInstant(),
                resultSet.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime databaseTime(java.time.Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }

    private static CatalogConflictException duplicateName() {
        return new CatalogConflictException(
                "DUPLICATE_GROUP_NAME", "A group with this name already exists next to it");
    }
}
