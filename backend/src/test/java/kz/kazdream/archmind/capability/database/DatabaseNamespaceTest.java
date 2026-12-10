package kz.kazdream.archmind.capability.database;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DatabaseNamespaceTest {

    @Test
    void treatsImplicitAndExplicitPostgresDefaultPortAsOneDatabase() {
        assertThat(DatabaseNamespace.fromJdbcUrl("jdbc:postgresql://db.internal/app"))
                .isEqualTo(DatabaseNamespace.fromJdbcUrl("jdbc:postgresql://DB.INTERNAL:5432/app"));
    }

    @Test
    void distinguishesHostsPortsAndDatabaseNames() {
        var baseline = DatabaseNamespace.fromJdbcUrl("jdbc:postgresql://one:5432/app");

        assertThat(DatabaseNamespace.fromJdbcUrl("jdbc:postgresql://two:5432/app"))
                .isNotEqualTo(baseline);
        assertThat(DatabaseNamespace.fromJdbcUrl("jdbc:postgresql://one:5433/app"))
                .isNotEqualTo(baseline);
        assertThat(DatabaseNamespace.fromJdbcUrl("jdbc:postgresql://one:5432/other"))
                .isNotEqualTo(baseline);
    }

    @Test
    void ignoresCredentialsAndSecretQueryParametersInIdentity() {
        assertThat(DatabaseNamespace.fromJdbcUrl(
                        "jdbc:postgresql://user:secret@db.internal:5432/app?password=hidden"))
                .isEqualTo(DatabaseNamespace.fromJdbcUrl("jdbc:postgresql://db.internal/app"));
    }

    @Test
    void allowsAnExplicitTableDatabaseToOverrideTheUrlDefault() {
        assertThat(DatabaseNamespace.fromJdbcUrl(
                        "jdbc:clickhouse://db.internal/default", "analytics"))
                .isEqualTo(DatabaseNamespace.fromJdbcUrl(
                        "jdbc:clickhouse://db.internal/analytics"));
    }
}
