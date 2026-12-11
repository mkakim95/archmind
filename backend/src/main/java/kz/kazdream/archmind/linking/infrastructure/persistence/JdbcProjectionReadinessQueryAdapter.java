package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class JdbcProjectionReadinessQueryAdapter implements ProjectionReadinessQueryPort {

    private final JdbcClient jdbc;

    public JdbcProjectionReadinessQueryAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ProjectionAvailability aggregate(Set<UUID> selectedServiceIds) {
        if (selectedServiceIds == null || selectedServiceIds.isEmpty()) {
            return ProjectionAvailability.NOT_BUILT;
        }
        Map<UUID, ProjectionStatus> details = statuses(selectedServiceIds);
        if (details.size() != selectedServiceIds.size()) {
            return ProjectionAvailability.NOT_BUILT;
        }
        EnumSet<ProjectionAvailability> statuses = details.values().stream()
                .map(ProjectionStatus::availability)
                .collect(java.util.stream.Collectors.toCollection(
                        () -> EnumSet.noneOf(ProjectionAvailability.class)));
        if (statuses.contains(ProjectionAvailability.REINDEX_REQUIRED)) {
            return ProjectionAvailability.REINDEX_REQUIRED;
        }
        if (statuses.contains(ProjectionAvailability.FAILED)) {
            return ProjectionAvailability.FAILED;
        }
        if (statuses.contains(ProjectionAvailability.NOT_BUILT)) {
            return ProjectionAvailability.NOT_BUILT;
        }
        if (statuses.contains(ProjectionAvailability.PENDING)) {
            return ProjectionAvailability.PENDING;
        }
        return ProjectionAvailability.READY;
    }

    @Override
    public Map<UUID, ProjectionStatus> statuses(Set<UUID> serviceIds) {
        if (serviceIds == null || serviceIds.isEmpty()) {
            return Map.of();
        }
        List<Map.Entry<UUID, ProjectionStatus>> rows = jdbc.sql("""
                        SELECT CASE
                            WHEN frontier.service_id IS NULL THEN 'NOT_BUILT'
                            WHEN frontier.status = 'REINDEX_REQUIRED' THEN 'REINDEX_REQUIRED'
                            WHEN frontier.status = 'FAILED' THEN 'FAILED'
                            WHEN frontier.status = 'NOT_BUILT' THEN 'NOT_BUILT'
                            WHEN frontier.status = 'PENDING' THEN 'PENDING'
                            WHEN frontier.analysis_contract_version IS DISTINCT FROM contract.analysis_contract_version
                                THEN 'REINDEX_REQUIRED'
                            WHEN frontier.resolver_set_version IS DISTINCT FROM contract.resolver_set_version
                                THEN 'PENDING'
                            WHEN frontier.indexed_commit_id IS DISTINCT FROM indexed.id
                                THEN 'PENDING'
                            WHEN service.status <> 'ACTIVE'
                              OR catalog.last_indexing_status <> 'SUCCEEDED'
                                THEN 'NOT_BUILT'
                            ELSE 'READY'
                        END AS availability,
                        service.id AS service_id,
                        frontier_commit.commit_sha AS projection_commit_sha
                        FROM registered_service service
                        LEFT JOIN service_catalog_entry catalog ON catalog.service_id = service.id
                        LEFT JOIN indexed_commit indexed
                          ON indexed.service_id = service.id
                         AND indexed.branch_id = catalog.indexed_branch_id
                         AND indexed.commit_sha = catalog.last_indexed_commit
                        LEFT JOIN architecture_projection_frontier frontier
                          ON frontier.service_id = service.id
                        LEFT JOIN indexed_commit frontier_commit
                          ON frontier_commit.id = frontier.indexed_commit_id
                        CROSS JOIN architecture_projection_contract contract
                        WHERE contract.id = 1
                          AND service.id IN (:serviceIds)
                        """)
                .param("serviceIds", serviceIds)
                .query((rs, rowNumber) -> Map.entry(
                        rs.getObject("service_id", UUID.class),
                        new ProjectionStatus(
                                ProjectionAvailability.valueOf(rs.getString("availability")),
                                rs.getString("projection_commit_sha"))))
                .list();
        Map<UUID, ProjectionStatus> result = new LinkedHashMap<>();
        rows.forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return Map.copyOf(result);
    }
}
