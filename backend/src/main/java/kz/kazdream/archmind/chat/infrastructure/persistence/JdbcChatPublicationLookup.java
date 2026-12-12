package kz.kazdream.archmind.chat.infrastructure.persistence;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.chat.application.port.out.ChatPublicationLookup;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcChatPublicationLookup implements ChatPublicationLookup {
    private final JdbcClient jdbc;

    public JdbcChatPublicationLookup(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> revisions(Set<UUID> serviceIds) {
        return jdbc.sql("""
                SELECT jsonb_build_array(s.id, s.status, s.display_name, c.repository_id, c.indexed_branch_id,
                        c.last_indexed_commit, c.last_indexing_status, c.publication_generation,
                        f.indexed_commit_id, f.requested_generation, f.completed_generation, f.status,
                        contract.analysis_contract_version, contract.resolver_set_version)::text
                FROM registered_service s
                JOIN service_catalog_entry c ON c.service_id=s.id
                LEFT JOIN architecture_projection_frontier f ON f.service_id=s.id
                CROSS JOIN architecture_projection_contract contract
                WHERE s.id IN (:ids) ORDER BY s.id
                """).param("ids", serviceIds).query(String.class).list();
    }
}
