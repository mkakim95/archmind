package kz.kazdream.archmind.analysis.java;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedRelation;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;

/** Preserves capability extractor order while de-duplicating identical facts. */
final class JavaAnalysisCollector {

    private final List<AnalyzedNode> nodes = new ArrayList<>();
    private final List<AnalyzedRelation> relations = new ArrayList<>();
    private final Set<String> nodeIdentities = new LinkedHashSet<>();
    private final Set<String> relationIdentities = new LinkedHashSet<>();

    void addNode(AnalyzedNode node) {
        String identity = node.type() + ":" + node.stableKey() + ":"
                + node.evidence().fingerprint();
        if (nodeIdentities.add(identity)) {
            nodes.add(node);
        }
    }

    void addRelation(AnalyzedRelation relation) {
        String identity = relation.type() + ":" + relation.stableKey() + ":"
                + relation.evidence().fingerprint();
        if (relationIdentities.add(identity)) {
            relations.add(relation);
        }
    }

    FileAnalysisResult result() {
        return new FileAnalysisResult(
                List.copyOf(nodes),
                List.copyOf(relations),
                List.of());
    }
}
