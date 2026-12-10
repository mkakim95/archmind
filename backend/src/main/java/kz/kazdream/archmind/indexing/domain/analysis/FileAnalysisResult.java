package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.ArrayList;
import java.util.List;

public record FileAnalysisResult(
        List<AnalyzedNode> nodes,
        List<AnalyzedRelation> relations,
        List<SemanticChunkCandidate> chunks) {

    public FileAnalysisResult {
        nodes = List.copyOf(nodes);
        relations = List.copyOf(relations);
        chunks = List.copyOf(chunks);
    }

    public static FileAnalysisResult empty() {
        return new FileAnalysisResult(List.of(), List.of(), List.of());
    }

    public static FileAnalysisResult merge(List<FileAnalysisResult> results) {
        List<AnalyzedNode> nodes = new ArrayList<>();
        List<AnalyzedRelation> relations = new ArrayList<>();
        List<SemanticChunkCandidate> chunks = new ArrayList<>();
        for (FileAnalysisResult result : results) {
            nodes.addAll(result.nodes());
            relations.addAll(result.relations());
            chunks.addAll(result.chunks());
        }
        return new FileAnalysisResult(nodes, relations, chunks);
    }
}
