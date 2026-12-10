package fixtures;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Every method declares its query in a local variable that reuses the same
 * name. Only the query declared in the enclosing method may describe a call.
 */
class ScopedSqlQueries {

    private static final String AUDIT_TABLE = "app.resource_audit";

    private final JdbcTemplate jdbcTemplate;

    ScopedSqlQueries(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void insertResource() {
        String sql = "INSERT INTO app.resource(id) VALUES (1)";
        jdbcTemplate.update(sql);
    }

    void findResource() {
        String sql = "SELECT * FROM app.resource WHERE id = ?";
        jdbcTemplate.query(sql, row -> null);
    }

    void purgeAudit() {
        String sql = "DELETE FROM " + AUDIT_TABLE + " WHERE id = 1";
        jdbcTemplate.update(sql);
    }
}
