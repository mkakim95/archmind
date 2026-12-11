package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Non-secret repository facts that are safe to share between file analyzers in
 * one indexing pass.
 */
public record RepositoryAnalysisContext(
        Map<String, String> configurationProperties,
        Map<String, String> configurationPropertyPrefixes,
        Map<String, DatabaseTableMapping> entityTables,
        Map<SnapshotFile, List<AnalyzedNode>> snapshotNodesByFile) {

    private static final RepositoryAnalysisContext EMPTY =
            new RepositoryAnalysisContext(Map.of(), Map.of(), Map.of());

    public RepositoryAnalysisContext(
            Map<String, String> configurationProperties,
            Map<String, String> configurationPropertyPrefixes,
            Map<String, DatabaseTableMapping> entityTables) {
        this(configurationProperties, configurationPropertyPrefixes, entityTables, Map.of());
    }

    public RepositoryAnalysisContext {
        configurationProperties = immutableOrdered(configurationProperties);
        configurationPropertyPrefixes = immutableOrdered(configurationPropertyPrefixes);
        entityTables = immutableOrdered(entityTables);
        var nodes = new LinkedHashMap<SnapshotFile, List<AnalyzedNode>>();
        snapshotNodesByFile.forEach((path, values) -> nodes.put(path, List.copyOf(values)));
        snapshotNodesByFile = Collections.unmodifiableMap(nodes);
    }

    public static RepositoryAnalysisContext empty() {
        return EMPTY;
    }

    public RepositoryAnalysisContext merge(RepositoryAnalysisContext other) {
        if (other == null || other == EMPTY) {
            return this;
        }
        if (this == EMPTY) {
            return other;
        }
        var nodes = new LinkedHashMap<>(snapshotNodesByFile);
        other.snapshotNodesByFile.forEach((path, values) -> nodes.merge(path, values, (left, right) -> {
            var combined = new ArrayList<>(left);
            combined.addAll(right);
            return combined;
        }));
        return new RepositoryAnalysisContext(
                merged(configurationProperties, other.configurationProperties),
                merged(configurationPropertyPrefixes, other.configurationPropertyPrefixes),
                merged(entityTables, other.entityTables), nodes);
    }

    private static <T> Map<String, T> merged(Map<String, T> left, Map<String, T> right) {
        Map<String, T> result = new LinkedHashMap<>(left);
        result.putAll(right);
        return result;
    }

    private static <T> Map<String, T> immutableOrdered(Map<String, T> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    public List<AnalyzedNode> snapshotNodes(IndexingFileInput file) {
        return snapshotNodesByFile.getOrDefault(SnapshotFile.of(file), List.of());
    }

    public record SnapshotFile(UUID repositoryId, String commitSha, String path) {
        public static SnapshotFile of(IndexingFileInput file) {
            return new SnapshotFile(file.repositoryId(), file.commitSha(), file.path());
        }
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
