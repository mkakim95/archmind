package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.application.port.in.ScopeNeighborLookup;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcScopeNeighborLookup implements ScopeNeighborLookup {
    private final JdbcClient jdbc;

    public JdbcScopeNeighborLookup(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Neighbor> find(Set<UUID> serviceIds) {
        return jdbc.sql("""
                SELECT DISTINCT ON (peer.service_id)
                       peer.service_id, seed.service_id AS selected_service_id, resource.display_name,
                       seed.id AS selected_interaction_id, peer.id AS neighbor_interaction_id
                FROM active_service_resource_interaction seed
                JOIN active_service_resource_interaction peer ON peer.resource_id = seed.resource_id
                JOIN canonical_architecture_resource resource ON resource.id = seed.resource_id
                WHERE seed.service_id IN (:ids) AND peer.service_id NOT IN (:ids)
                  AND seed.status = 'CONFIRMED' AND peer.status = 'CONFIRMED'
                  AND peer.attributes ->> 'direction' = CASE seed.attributes ->> 'direction'
                      WHEN 'SERVICE_TO_RESOURCE' THEN 'RESOURCE_TO_SERVICE'
                      WHEN 'RESOURCE_TO_SERVICE' THEN 'SERVICE_TO_RESOURCE' END
                ORDER BY peer.service_id, least(seed.confidence, peer.confidence) DESC,
                         resource.display_name, seed.id, peer.id
                """).param("ids", serviceIds)
                .query((rs, i) -> new Neighbor(rs.getObject("service_id", UUID.class),
                        rs.getObject("selected_service_id", UUID.class), rs.getString("display_name"),
                        rs.getObject("selected_interaction_id", UUID.class),
                        rs.getObject("neighbor_interaction_id", UUID.class))).list();
    }
}
