package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestFactSupport.evidence;
import static kz.kazdream.archmind.analysis.java.JavaRestFactSupport.linkedAttributes;

import java.util.LinkedHashMap;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.knowledge.domain.NodeType;

/** Emits unresolved REST client observations; cross-service resolution happens after indexing. */
final class JavaRestOutboundFactEmitter {

    void add(
            IndexingFileInput file,
            JavaAnalysisCollector facts,
            JavaRestOutboundObservation observation) {
        double confidence = observation.staticTarget()
                ? observation.conditional() ? 0.8 : 0.95
                : 0.55;
        AnalyzedEvidence evidence = evidence(
                file,
                observation.startLine(),
                observation.endLine(),
                confidence,
                "outbound:" + observation.symbolKey()).withInputs(observation.inputs());
        LinkedHashMap<String, Object> attributes = linkedAttributes(
                "kind", "HTTP_CLIENT_CALL",
                "client", observation.client(),
                "qualifiedName", observation.displayName(),
                "httpMethod", observation.httpMethod(),
                "path", observation.path(),
                "target", observation.target(),
                "targetIdentity", observation.staticTarget() ? observation.targetIdentity() : null,
                "targetProperty", observation.targetProperty(),
                "targetPath", observation.targetPath(),
                "targetStatus", observation.staticTarget() ? "PENDING_LINKING" : "UNRESOLVED",
                "unresolvedReason", observation.staticTarget() ? null : "DYNAMIC_TARGET",
                "requestType", observation.requestType(),
                "responseType", observation.responseType(),
                "responseBodyType", observation.responseBodyType());
        facts.addNode(new AnalyzedNode(
                NodeType.CODE_SYMBOL,
                observation.symbolKey(),
                RestAnalysisSupport.displayName(observation.displayName()),
                AnalysisJson.object(attributes),
                evidence));
    }
}
