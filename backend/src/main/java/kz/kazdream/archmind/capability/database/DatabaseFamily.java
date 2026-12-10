package kz.kazdream.archmind.capability.database;

import java.util.Locale;
import java.util.Optional;

/**
 * JDBC families this capability recognizes. Every family-specific decision is
 * one entry here: the default port that makes an implicit and an explicit port
 * the same physical database, and whether a two-part written identifier
 * qualifies a table with a database or with a schema. A constant name is the
 * JDBC scheme in upper case and doubles as the stored database type.
 */
public enum DatabaseFamily {
    POSTGRESQL(5432, Qualifier.SCHEMA),
    CLICKHOUSE(8123, Qualifier.DATABASE);

    private final int defaultPort;
    private final Qualifier qualifier;

    DatabaseFamily(int defaultPort, Qualifier qualifier) {
        this.defaultPort = defaultPort;
        this.qualifier = qualifier;
    }

    /** Database type stored on analyzed facts, such as {@code POSTGRESQL}. */
    public String type() {
        return name();
    }

    /** JDBC scheme, such as {@code postgresql} in {@code jdbc:postgresql://...}. */
    public String scheme() {
        return name().toLowerCase(Locale.ROOT);
    }

    public int defaultPort() {
        return defaultPort;
    }

    /** True when {@code first.second} names a database rather than a schema. */
    public boolean qualifiedByDatabase() {
        return qualifier == Qualifier.DATABASE;
    }

    /** Resolves a family from its scheme or stored type, in any case. */
    public static Optional<DatabaseFamily> of(String schemeOrType) {
        if (schemeOrType == null || schemeOrType.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(schemeOrType.strip().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException unsupported) {
            return Optional.empty();
        }
    }

    public static Optional<DatabaseFamily> ofJdbcUrl(String jdbcUrl) {
        return of(DatabaseNamespace.family(jdbcUrl));
    }

    private enum Qualifier {
        SCHEMA,
        DATABASE
    }
}
