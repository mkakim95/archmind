package com.acme.source;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@Entity
@Table(name = "revised_resources", schema = "application")
class ResourceEntity {
    @Id String id;
}

interface ResourceRepository extends JpaRepository<ResourceEntity, String> {
    @Query(value = "SELECT * FROM application.revised_resources WHERE id = :id", nativeQuery = true)
    ResourceEntity findNative(String id);
}

class ResourcePersistence {

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate clickHouseJdbc;

    ResourcePersistence(
            JdbcTemplate jdbc,
            @Qualifier("clickHouseNamedParameterJdbcTemplate")
            NamedParameterJdbcTemplate clickHouseJdbc) {
        this.jdbc = jdbc;
        this.clickHouseJdbc = clickHouseJdbc;
    }

    void storeAudit() {
        jdbc.update("INSERT INTO application.resource_audit(id) VALUES (1)");
        jdbc.query("SELECT * FROM application.revised_resources", row -> null);
        clickHouseJdbc.query(
                "SELECT * FROM analytics.resource_events",
                java.util.Map.of(),
                row -> null);
    }
}
