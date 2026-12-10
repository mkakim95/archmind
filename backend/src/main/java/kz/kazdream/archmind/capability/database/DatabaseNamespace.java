package kz.kazdream.archmind.capability.database;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import kz.kazdream.archmind.linking.domain.StableHash;

/** JDBC capability-specific physical database identity without retaining a connection URL. */
public final class DatabaseNamespace {

    private DatabaseNamespace() {}

    public static Optional<String> fromJdbcUrl(String jdbcUrl) {
        return fromJdbcUrl(jdbcUrl, null);
    }

    public static Optional<String> fromJdbcUrl(String jdbcUrl, String databaseOverride) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:")) {
            return Optional.empty();
        }
        try {
            URI uri = new URI(jdbcUrl.substring("jdbc:".length()));
            String family = lower(uri.getScheme());
            String host = lower(uri.getHost());
            String database = databaseOverride == null || databaseOverride.isBlank()
                    ? database(uri.getPath())
                    : databaseOverride.strip();
            int effectivePort = uri.getPort() >= 0
                    ? uri.getPort()
                    : DatabaseFamily.of(family).map(DatabaseFamily::defaultPort).orElse(-1);
            if (family == null || host == null || database == null || effectivePort < 1) {
                return Optional.empty();
            }
            return Optional.of(StableHash.sha256(
                    family + "|" + host + "|" + effectivePort + "|" + database));
        } catch (URISyntaxException | RuntimeException ignored) {
            return Optional.empty();
        }
    }

    public static String family(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:")) {
            return null;
        }
        int end = jdbcUrl.indexOf(':', "jdbc:".length());
        if (end < 0) {
            return null;
        }
        return jdbcUrl.substring("jdbc:".length(), end).strip().toUpperCase(Locale.ROOT);
    }

    /**
     * Database a JDBC URL points at. Namespace identity and every stored
     * database name must come from this one parser, otherwise facts and the
     * configuration that confirms them stop matching.
     */
    public static String databaseName(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:")) {
            return null;
        }
        try {
            return database(new URI(jdbcUrl.substring("jdbc:".length())).getPath());
        } catch (URISyntaxException | RuntimeException ignored) {
            return null;
        }
    }

    private static String database(String path) {
        if (path == null || path.isBlank() || "/".equals(path)) {
            return null;
        }
        String value = path.startsWith("/") ? path.substring(1) : path;
        int slash = value.indexOf('/');
        String database = slash < 0 ? value : value.substring(0, slash);
        return database.isBlank() ? null : database;
    }

    private static String lower(String value) {
        return value == null || value.isBlank() ? null : value.toLowerCase(Locale.ROOT);
    }
}
