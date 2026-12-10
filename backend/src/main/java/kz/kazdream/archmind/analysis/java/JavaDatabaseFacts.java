package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.linkedAttributes;

import java.util.Map;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedRelation;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.NodeReference;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;

/** Emits database and table facts shared by Java JPA and SQL capabilities. */
final class JavaDatabaseFacts {

    private JavaDatabaseFacts() {
    }

    static AnalyzedNode addTableFacts(
            IndexingFileInput file,
            DatabaseTableMapping mapping,
            AnalyzedEvidence evidence,
            RepositoryAnalysisContext context,
            JavaAnalysisCollector facts) {
        return addTableFacts(file, mapping, evidence, context, Map.of(), facts);
    }

    static AnalyzedNode addTableFacts(
            IndexingFileInput file,
            DatabaseTableMapping mapping,
            AnalyzedEvidence evidence,
            RepositoryAnalysisContext context,
            Map<String, ?> additionalAttributes,
            JavaAnalysisCollector facts) {
        DatabaseTableMapping confirmed = DatabaseTableFacts.confirmed(mapping, context);
        Map<String, Object> attributes = new java.util.LinkedHashMap<>();
        attributes.putAll(additionalAttributes);
        attributes.put(
                "databaseNamespace",
                DatabaseTableFacts.namespaceKey(
                        context, confirmed.databaseType(), confirmed.database()));
        AnalyzedNode table = DatabaseTableFacts.tableNode(
                file.serviceId(), confirmed, attributes, evidence);
        facts.addNode(table);
        AnalyzedNode database = DatabaseTableFacts.databaseNode(file.serviceId(), confirmed, evidence);
        if (database != null) {
            facts.addNode(database);
        }
        return table;
    }

    static void addTableRelation(
            RelationType type,
            String symbolKey,
            AnalyzedNode table,
            String access,
            String operation,
            AnalyzedEvidence evidence,
            JavaAnalysisCollector facts) {
        facts.addRelation(new AnalyzedRelation(
                type,
                RestAnalysisSupport.boundedKey(
                        type == RelationType.READS_TABLE ? "reads:" : "writes:",
                        symbolKey + "->" + table.stableKey()),
                new NodeReference(NodeType.CODE_SYMBOL, symbolKey),
                table.reference(),
                AnalysisJson.object(linkedAttributes(
                        "access", access,
                        "operation", operation,
                        "verified", true)),
                evidence));
    }
}
