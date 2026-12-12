package kz.kazdream.archmind.analysis.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import kz.kazdream.archmind.capability.database.DatabaseFamily;
import kz.kazdream.archmind.capability.database.DatabaseNamespace;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.ContentDigest;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;
import kz.kazdream.archmind.knowledge.domain.NodeType;

/**
 * One table identity for every analyzer. A table observed in application code
 * and the same table declared in a schema definition must produce the same node
 * key, otherwise their facts cannot be related.
 */
public final class DatabaseTableFacts {

    private static final String UNRESOLVED = "UNRESOLVED";

    private static final String FAMILY = "jdbc-family";
    private static final String PROPERTY = "spring-property";
    private static final String DATASOURCE = "spring.datasource.url";

    private DatabaseTableFacts() {}

    /** Family scans also depend on additions, including the first URL for an otherwise missing family. */
    public static void collectBindings(Map<String, String> properties, Map<AnalysisInput.Key, AnalysisInput> bindings) {
        bindings.keySet().removeIf(key -> key.namespace().equals(FAMILY));
        for (var family : DatabaseFamily.values()) {
            var urls = properties.entrySet().stream()
                    .filter(entry -> family.type().equals(DatabaseNamespace.family(entry.getValue())))
                    .sorted(Map.Entry.comparingByKey()).toList();
            if (urls.isEmpty()) {
                continue;
            }
            StringBuilder digest = new StringBuilder();
            var origins = new ArrayList<AnalysisInput.Origin>();
            for (var url : urls) {
                var input = bindings.get(new AnalysisInput.Key(PROPERTY, url.getKey()));
                AnalysisInput.append(digest, input.signature());
                origins.addAll(input.origins());
            }
            var state = urls.stream().map(Map.Entry::getValue).distinct().count() == 1
                    ? AnalysisInput.State.RESOLVED : AnalysisInput.State.AMBIGUOUS;
            var input = new AnalysisInput(FAMILY, family.type(), state, ContentDigest.sha256(digest.toString()), origins);
            bindings.put(input.id(), input);
        }
    }

    /** Database a repository talks to, as far as its configuration reveals it. */
    public static DatabaseIdentity primaryIdentity(RepositoryAnalysisContext context) {
        String datasource = context.configurationProperties().get(DATASOURCE);
        var primary = context.input(PROPERTY, DATASOURCE);
        return DatabaseFamily.ofJdbcUrl(datasource)
                .map(family -> new DatabaseIdentity(
                        family.type(),
                        DatabaseNamespace.databaseName(datasource),
                        DatabaseNamespace.fromJdbcUrl(datasource).orElse(null),
                        List.of(primary, context.input(FAMILY, family.type()))))
                .orElseGet(() -> new DatabaseIdentity(UNRESOLVED, null, null, List.of(primary)));
    }

    public static DatabaseIdentity configuredIdentity(
            RepositoryAnalysisContext context,
            String type,
            String keyFragment) {
        var family = context.input(FAMILY, type);
        var candidates = context.configurationProperties().entrySet().stream()
                .filter(entry -> entry.getKey().contains(keyFragment) && entry.getKey().endsWith(".url"))
                .map(Map.Entry::getValue)
                .filter(value -> value.startsWith("jdbc:" + keyFragment + ":"))
                .distinct().toList();
        if (candidates.size() != 1) {
            return new DatabaseIdentity(type, null, null, List.of(family));
        }
        var value = candidates.getFirst();
        return new DatabaseIdentity(type, DatabaseNamespace.databaseName(value),
                DatabaseNamespace.fromJdbcUrl(value).orElse(null), List.of(family));
    }

    /** Splits a written identifier such as {@code schema.table} against a database. */
    public static DatabaseTableMapping mapping(DatabaseIdentity database, String identifier) {
        String[] parts = normalizeIdentifier(identifier).split("\\.");
        String schema = null;
        String databaseName = database.name();
        String table = parts[parts.length - 1];
        if (parts.length == 2) {
            if (qualifiedByDatabase(database.type())) {
                databaseName = parts[0];
            } else {
                schema = parts[0];
            }
        } else if (parts.length == 3) {
            databaseName = parts[0];
            schema = parts[1];
        }
        return new DatabaseTableMapping(
                database.type(), databaseName, schema, table, true, parts.length >= 2);
    }

    /** Fills in a database that the repository configuration confirms. */
    public static DatabaseTableMapping confirmed(
            DatabaseTableMapping mapping,
            RepositoryAnalysisContext context) {
        if (mapping.databaseType() != null && !UNRESOLVED.equals(mapping.databaseType())) {
            return mapping;
        }
        DatabaseIdentity database = primaryIdentity(context);
        if (UNRESOLVED.equals(database.type())) {
            return mapping;
        }
        return new DatabaseTableMapping(
                database.type(), database.name(), mapping.schema(), mapping.table(),
                mapping.explicit(), mapping.schemaQualified());
    }

    /** Name a reader recognizes, such as {@code schema.table}. */
    public static String qualifiedTable(DatabaseTableMapping mapping) {
        List<String> parts = new ArrayList<>();
        if (mapping.database() != null && qualifiedByDatabase(mapping.databaseType())) {
            parts.add(mapping.database());
        }
        if (mapping.schema() != null) {
            parts.add(mapping.schema());
        }
        parts.add(mapping.table());
        return String.join(".", parts);
    }

    public static String tableKey(DatabaseTableMapping mapping) {
        String databaseType = Objects.requireNonNullElse(mapping.databaseType(), UNRESOLVED);
        return AnalysisKeys.boundedKey(
                "database-table:", databaseType + ":" + Objects.toString(mapping.database(), "")
                        + ":" + Objects.toString(mapping.schema(), "") + ":" + mapping.table());
    }

    public static AnalyzedNode tableNode(
            UUID serviceId,
            DatabaseTableMapping mapping,
            Map<String, ?> additionalAttributes,
            AnalyzedEvidence evidence) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("databaseType", Objects.requireNonNullElse(mapping.databaseType(), UNRESOLVED));
        attributes.put("database", mapping.database());
        attributes.put("schema", mapping.schema());
        attributes.put("table", mapping.table());
        attributes.put("explicit", mapping.explicit());
        attributes.put("schemaQualified", mapping.schemaQualified());
        attributes.putAll(additionalAttributes);
        attributes.put("owningServiceId", serviceId.toString());
        return new AnalyzedNode(
                NodeType.DATABASE_TABLE,
                tableKey(mapping),
                AnalysisKeys.displayName(qualifiedTable(mapping)),
                AnalysisJson.object(attributes),
                evidence);
    }

    /** Present only when the configuration names the database the table lives in. */
    public static AnalyzedNode databaseNode(
            UUID serviceId,
            DatabaseTableMapping mapping,
            AnalyzedEvidence evidence) {
        String databaseType = Objects.requireNonNullElse(mapping.databaseType(), UNRESOLVED);
        if (UNRESOLVED.equals(databaseType)) {
            return null;
        }
        String databaseName = mapping.database() == null
                ? databaseType.toLowerCase(Locale.ROOT)
                : mapping.database();
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("databaseType", databaseType);
        attributes.put("database", mapping.database());
        attributes.put("owningServiceId", serviceId.toString());
        return new AnalyzedNode(
                NodeType.DATABASE,
                AnalysisKeys.boundedKey("database:", databaseType + ":" + databaseName),
                AnalysisKeys.displayName(databaseName),
                AnalysisJson.object(attributes),
                evidence);
    }

    public static String normalizeIdentifier(String value) {
        return value.replace("`", "").replace("\"", "").strip();
    }

    /** Rejects identifiers that were built at runtime rather than written down. */
    public static boolean reliableIdentifier(String value) {
        return value.matches("[A-Za-z_][A-Za-z0-9_$]*(\\.[A-Za-z_][A-Za-z0-9_$]*){0,2}");
    }

    private static boolean qualifiedByDatabase(String databaseType) {
        return DatabaseFamily.of(databaseType)
                .filter(DatabaseFamily::qualifiedByDatabase)
                .isPresent();
    }

    public static String namespaceKey(
            RepositoryAnalysisContext context, String databaseType) {
        return namespaceKey(context, databaseType, null);
    }

    public static String namespaceKey(
            RepositoryAnalysisContext context, String databaseType, String databaseName) {
        if (context == null || databaseType == null || UNRESOLVED.equals(databaseType)) {
            return null;
        }
        List<String> namespaces = context.configurationProperties().values().stream()
                .filter(value -> databaseType.equalsIgnoreCase(DatabaseNamespace.family(value)))
                .map(value -> DatabaseNamespace.fromJdbcUrl(value, databaseName))
                .flatMap(java.util.Optional::stream)
                .distinct()
                .toList();
        return namespaces.size() == 1 ? namespaces.getFirst() : null;
    }

    public record DatabaseIdentity(String type, String name, String namespaceKey, List<AnalysisInput> inputs) {}
}
