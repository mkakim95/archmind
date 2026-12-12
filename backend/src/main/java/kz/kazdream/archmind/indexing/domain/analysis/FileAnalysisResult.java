package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

public record FileAnalysisResult(
        List<AnalyzedNode> nodes,
        List<AnalyzedRelation> relations,
        List<SemanticChunkCandidate> chunks,
        List<AnalysisInput> inputs,
        List<AnalysisContribution> contributions) {

    public FileAnalysisResult(List<AnalyzedNode> nodes, List<AnalyzedRelation> relations,
                              List<SemanticChunkCandidate> chunks) {
        this(nodes, relations, chunks, Stream.concat(nodes.stream().map(AnalyzedNode::evidence),
                        relations.stream().map(AnalyzedRelation::evidence))
                .flatMap(evidence -> evidence.inputs().stream()).toList(), List.of());
    }

    public FileAnalysisResult {
        nodes = List.copyOf(nodes);
        relations = List.copyOf(relations);
        chunks = List.copyOf(chunks);
        inputs = AnalysisInput.sorted(inputs);
        contributions = List.copyOf(contributions);
    }

    public static FileAnalysisResult empty() {
        return new FileAnalysisResult(List.of(), List.of(), List.of());
    }

    public static FileAnalysisResult merge(List<FileAnalysisResult> results) {
        List<AnalyzedNode> nodes = new ArrayList<>();
        List<AnalyzedRelation> relations = new ArrayList<>();
        List<SemanticChunkCandidate> chunks = new ArrayList<>();
        List<AnalysisInput> inputs = new ArrayList<>();
        List<AnalysisContribution> contributions = new ArrayList<>();
        for (FileAnalysisResult result : results) {
            nodes.addAll(result.nodes());
            relations.addAll(result.relations());
            chunks.addAll(result.chunks());
            inputs.addAll(result.inputs());
            contributions.addAll(result.contributions());
        }
        return new FileAnalysisResult(nodes, relations, chunks, inputs, contributions);
    }
}
