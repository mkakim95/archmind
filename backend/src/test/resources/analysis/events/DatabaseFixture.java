package fixtures;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import org.hibernate.annotations.Formula;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@Entity
@Table(name = "orders", schema = "sales")
class OrderEntity {
    @Id
    @GeneratedValue
    @Column(name = "order_id", nullable = false, columnDefinition = "BIGINT")
    Long id;

    @Column(name = "status_code", nullable = false, columnDefinition = "VARCHAR(32)")
    String status;

    @Column
    String externalReference;

    @ManyToOne
    @JoinColumn(name = "customer_id", nullable = false)
    CustomerEntity customer;

    @OneToMany
    @JoinColumn(name = "order_id")
    java.util.List<OrderLineEntity> lines;

    @Embedded
    Address address;

    @Formula("price * quantity")
    java.math.BigDecimal total;
}

@Entity
class RuntimeNamedEntity {
    @Id Long id;
}

interface OrderRepository extends JpaRepository<OrderEntity, Long> {
    @Query(value = "SELECT * FROM sales.orders WHERE id = :id", nativeQuery = true)
    OrderEntity findNative(long id);
}

class PostgresQueries {
    private final JdbcTemplate jdbcTemplate;

    @Value("${reporting.table}")
    private String reportingTable;

    PostgresQueries(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void execute() {
        jdbcTemplate.query("SELECT * FROM sales.orders", row -> null);
        jdbcTemplate.update("UPDATE sales.orders SET status = 'DONE'");
        jdbcTemplate.update("INSERT INTO sales.order_audit(id) VALUES (1)");
        jdbcTemplate.update("DELETE FROM sales.order_audit WHERE id = 1");
        jdbcTemplate.query("SELECT * FROM %s".formatted(reportingTable), row -> null);
    }

    void dynamic(String table) {
        jdbcTemplate.query("SELECT * FROM %s".formatted(table), row -> null);
    }
}

class ClickHouseQueries {
    private final NamedParameterJdbcTemplate clickHouseJdbcTemplate;

    ClickHouseQueries(
            @Qualifier("clickHouseNamedParameterJdbcTemplate")
            NamedParameterJdbcTemplate clickHouseJdbcTemplate) {
        this.clickHouseJdbcTemplate = clickHouseJdbcTemplate;
    }

    void read() {
        clickHouseJdbcTemplate.query("SELECT * FROM packet.calls", java.util.Map.of(), row -> null);
    }
}
