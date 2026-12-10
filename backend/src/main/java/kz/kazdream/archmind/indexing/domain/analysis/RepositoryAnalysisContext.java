package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Non-secret repository facts that are safe to share between file analyzers in
 * one indexing pass.
 */
public record RepositoryAnalysisContext(
        Map<String, String> configurationProperties,
        Map<String, String> configurationPropertyPrefixes,
        Map<String, DatabaseTableMapping> entityTables) {

    private static final RepositoryAnalysisContext EMPTY =
            new RepositoryAnalysisContext(Map.of(), Map.of(), Map.of());

    public RepositoryAnalysisContext {
        configurationProperties = immutableOrdered(configurationProperties);
        configurationPropertyPrefixes = immutableOrdered(configurationPropertyPrefixes);
        entityTables = immutableOrdered(entityTables);
    }

    public static RepositoryAnalysisContext empty() {
        return EMPTY;
    }

    public RepositoryAnalysisContext merge(RepositoryAnalysisContext other) {
        if (other == null || other == EMPTY) {
            return this;
        }
        return new RepositoryAnalysisContext(
                merged(configurationProperties, other.configurationProperties),
                merged(configurationPropertyPrefixes, other.configurationPropertyPrefixes),
                merged(entityTables, other.entityTables));
    }

    private static <T> Map<String, T> merged(Map<String, T> left, Map<String, T> right) {
        Map<String, T> result = new LinkedHashMap<>(left);
        result.putAll(right);
        return result;
    }

    private static <T> Map<String, T> immutableOrdered(Map<String, T> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    public record DatabaseTableMapping(
            String databaseType,
            String database,
            String schema,
            String table,
            boolean explicit,
            boolean schemaQualified) {

        public DatabaseTableMapping(
                String databaseType,
                String database,
                String schema,
                String table,
                boolean explicit) {
            this(databaseType, database, schema, table, explicit, schema != null && !schema.isBlank());
        }
    }
}
