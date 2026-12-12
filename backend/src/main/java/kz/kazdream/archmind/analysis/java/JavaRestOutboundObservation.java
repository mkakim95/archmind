package kz.kazdream.archmind.analysis.java;

import java.util.List;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;

record JavaRestOutboundObservation(
        String symbolKey,
        String displayName,
        String client,
        String httpMethod,
        String path,
        String target,
        String targetIdentity,
        String requestType,
        String responseType,
        String responseBodyType,
        int startLine,
        int endLine,
        boolean staticTarget,
        boolean conditional,
        List<AnalysisInput> inputs,
        String targetProperty,
        String targetPath) {

    JavaRestOutboundObservation {
        inputs = List.copyOf(inputs);
    }
}
