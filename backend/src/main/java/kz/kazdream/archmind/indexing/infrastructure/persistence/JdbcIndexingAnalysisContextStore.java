package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.IndexingAnalysisContextStore;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcIndexingAnalysisContextStore implements IndexingAnalysisContextStore {

    private final JdbcClient jdbc;

    public JdbcIndexingAnalysisContextStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public RepositoryAnalysisContext loadAnalysisContext(UUID repositoryId, Set<String> excludedPaths) {
        List<ContextFact> facts = jdbc.sql("""
                        SELECT DISTINCT
                            e.file_path,
                            node.attributes ->> 'kind' AS kind,
                            node.attributes ->> 'key' AS property_key,
                            node.attributes ->> 'resolvedValue' AS resolved_value,
                            node.attributes ->> 'qualifiedName' AS qualified_name,
                            node.attributes ->> 'prefix' AS property_prefix,
                            node.attributes ->> 'databaseType' AS database_type,
                            node.attributes ->> 'database' AS database_name,
                            node.attributes ->> 'schema' AS schema_name,
                            node.attributes ->> 'table' AS table_name
                        FROM architecture_node node
                        JOIN architecture_node_evidence link ON link.node_id = node.id
                        JOIN evidence e ON e.id = link.evidence_id
                        WHERE e.repository_id = :repositoryId
                          AND e.retired_at IS NULL
                          AND node.node_type = 'CODE_SYMBOL'
                          AND node.attributes ->> 'kind' IN (
                              'CONFIGURATION_PROPERTY',
                              'CONFIGURATION_PROPERTIES_BINDING',
                              'JPA_ENTITY'
                          )
                        ORDER BY e.file_path, kind, qualified_name, property_key
                        """)
                .param("repositoryId", repositoryId)
                .query((rs, row) -> new ContextFact(
                        rs.getString("file_path"),
                        rs.getString("kind"),
                        rs.getString("property_key"),
                        rs.getString("resolved_value"),
                        rs.getString("qualified_name"),
                        rs.getString("property_prefix"),
                        rs.getString("database_type"),
                        rs.getString("database_name"),
                        rs.getString("schema_name"),
                        rs.getString("table_name")))
                .list();

        Map<String, Set<String>> propertyCandidates = new LinkedHashMap<>();
        Map<String, String> prefixes = new LinkedHashMap<>();
        Map<String, DatabaseTableMapping> entities = new LinkedHashMap<>();
        for (ContextFact fact : facts) {
            if (excludedPaths.contains(fact.filePath())) {
                continue;
            }
            if ("CONFIGURATION_PROPERTY".equals(fact.kind())
                    && fact.propertyKey() != null && fact.resolvedValue() != null) {
                propertyCandidates.computeIfAbsent(fact.propertyKey(), ignored -> new LinkedHashSet<>())
                        .add(fact.resolvedValue());
            } else if ("CONFIGURATION_PROPERTIES_BINDING".equals(fact.kind())
                    && fact.qualifiedName() != null && fact.propertyPrefix() != null) {
                prefixes.put(fact.qualifiedName(), fact.propertyPrefix());
                prefixes.put(simpleName(fact.qualifiedName()), fact.propertyPrefix());
            } else if ("JPA_ENTITY".equals(fact.kind())
                    && fact.qualifiedName() != null && fact.table() != null) {
                DatabaseTableMapping mapping = new DatabaseTableMapping(
                        fact.databaseType(), fact.database(), fact.schema(), fact.table(), true);
                entities.put(fact.qualifiedName(), mapping);
                entities.put(simpleName(fact.qualifiedName()), mapping);
            }
        }
        Map<String, String> properties = new LinkedHashMap<>();
        propertyCandidates.forEach((key, values) -> {
            if (values.size() == 1) {
                properties.put(key, values.iterator().next());
            }
        });
        return new RepositoryAnalysisContext(properties, prefixes, entities);
    }

    private static String simpleName(String qualifiedName) {
        int separator = Math.max(qualifiedName.lastIndexOf('.'), qualifiedName.lastIndexOf('$'));
        return separator < 0 ? qualifiedName : qualifiedName.substring(separator + 1);
    }

    private record ContextFact(
            String filePath,
            String kind,
            String propertyKey,
            String resolvedValue,
            String qualifiedName,
            String propertyPrefix,
            String databaseType,
            String database,
            String schema,
            String table) {}
}
