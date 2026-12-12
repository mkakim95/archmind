package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotation;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotationExpressions;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.callSiteKey;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.imports;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.importsPrefix;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.methodSymbolKey;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.qualifiedCallName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.qualifiedMethodName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.evidence;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.linkedAttributes;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.configuredProperty;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.resolve;
import static kz.kazdream.archmind.analysis.java.JavaKafkaFacts.addKafkaFacts;
import static kz.kazdream.archmind.analysis.java.JavaKafkaFacts.eventType;
import static kz.kazdream.archmind.analysis.java.JavaKafkaFacts.listenerEventType;
import static kz.kazdream.archmind.analysis.java.JavaKafkaFacts.listenerGroup;
import static kz.kazdream.archmind.analysis.java.JavaKafkaFacts.producerCall;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kz.kazdream.archmind.capability.kafka.KafkaClusterNamespace;
import kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.ResolvedValue;
import kz.kazdream.archmind.analysis.java.JavaKafkaFacts.ProducerCall;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;

/** Extracts Kafka listener and producer capabilities. */
final class KafkaCapabilityExtractor
        implements JavaEventDataCapabilityExtractor {

    @Override
    public void extract(
            JavaEventDataExtractionInput input,
            JavaAnalysisCollector facts) {
        String clusterNamespace = KafkaClusterNamespace.fromConfiguration(
                        input.repositoryContext().configurationProperties()
                                .get(KafkaClusterNamespace.BOOTSTRAP_SERVERS_PROPERTY))
                .orElse(null);
        analyzeKafkaListeners(
                input.ast(),
                input.ast().stringConstants().fields(),
                input.configuredFields(),
                input.repositoryContext(),
                clusterNamespace,
                facts);
        analyzeKafkaProducers(
                input.ast(),
                input.configuredFields(),
                input.repositoryContext(),
                clusterNamespace,
                facts);
    }

    private void analyzeKafkaListeners(
            JavaAstExtractionContext ast,
            Map<String, String> constants,
            Map<String, ResolvedValue> configuredFields,
            RepositoryAnalysisContext context,
            String clusterNamespace,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        Map<String, String> variableTypes = ast.variableTypes();
        if (!imports(
                unit,
                "org.springframework.kafka.annotation.KafkaListener")) {
            return;
        }
        for (MethodDeclaration method
                : unit.findAll(MethodDeclaration.class)) {
            Optional<AnnotationExpr> listener =
                    annotation(method, "KafkaListener");
            if (listener.isEmpty()) {
                continue;
            }
            List<Expression> topicExpressions =
                    annotationExpressions(
                            listener.get(),
                            "topics",
                            "value");
            if (topicExpressions.isEmpty()) {
                topicExpressions =
                        annotationExpressions(listener.get(), "topicPattern");
            }
            boolean patternTopic = !annotationExpressions(
                    listener.get(),
                    "topicPattern").isEmpty();
            ResolvedValue group = listenerGroup(
                    listener.get(),
                    constants,
                    configuredFields,
                    variableTypes,
                    context);
            String eventType = listenerEventType(method);
            String symbolKey =
                    methodSymbolKey(unit, method, "kafka-listener");
            int start = ast.line(listener.get(), true);
            int end = ast.line(method, false);
            List<ResolvedValue> topics = topicExpressions.stream()
                    .map(expression -> resolve(
                            expression,
                            constants,
                            configuredFields,
                            variableTypes,
                            context))
                    .map(value -> patternTopic
                            ? value.asUnresolved()
                            : value)
                    .toList();
            if (topics.isEmpty()) {
                topics = List.of(ResolvedValue.unresolved(
                        "<listener-container-topic>"));
            }
            boolean allResolved =
                    topics.stream().allMatch(ResolvedValue::resolved);
            AnalyzedEvidence listenerEvidence = evidence(
                    file,
                    start,
                    end,
                    allResolved ? 1.0 : 0.55,
                    "kafka-listener:" + symbolKey)
                    .withInputs(group.inputs());
            var cluster = List.of(context.input(SpringConfigurationFileAnalyzer.PROPERTY,
                    KafkaClusterNamespace.BOOTSTRAP_SERVERS_PROPERTY));
            var symbolEvidence = listenerEvidence
                    .withInputs(topics.stream().flatMap(topic -> topic.inputs().stream()).toList())
                    .withInputs(cluster);
            facts.addNode(new AnalyzedNode(
                    NodeType.CODE_SYMBOL,
                    symbolKey,
                    RestAnalysisSupport.displayName(
                            qualifiedMethodName(unit, method)),
                    AnalysisJson.object(linkedAttributes(
                            "kind", "KAFKA_CONSUMER",
                            "qualifiedName", qualifiedMethodName(unit, method),
                            "topics", topics.stream()
                                    .map(ResolvedValue::value)
                                    .toList(),
                            "topicResolved", allResolved,
                            "topicPattern", patternTopic,
                            "consumerGroup", group.value(),
                            "consumerGroupResolved", group.resolved(),
                            "eventClass", eventType,
                            "owningServiceId", file.serviceId().toString())),
                    symbolEvidence));
            for (ResolvedValue topic : topics) {
                addKafkaFacts(
                        RelationType.CONSUMES_EVENT,
                        symbolKey,
                        topic,
                        eventType,
                        group,
                        "KAFKA_LISTENER",
                        file.serviceId().toString(),
                        clusterNamespace,
                        listenerEvidence.withInputs(topic.inputs()).withInputs(cluster),
                        facts);
            }
        }
    }

    private void analyzeKafkaProducers(
            JavaAstExtractionContext ast,
            Map<String, ResolvedValue> configuredFields,
            RepositoryAnalysisContext context,
            String clusterNamespace,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        Map<String, String> variableTypes = ast.variableTypes();
        boolean springKafka =
                importsPrefix(unit, "org.springframework.kafka.");
        boolean kafkaClient =
                importsPrefix(unit, "org.apache.kafka.clients.producer.");
        if (!springKafka && !kafkaClient) {
            return;
        }
        for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
            ProducerCall producer = producerCall(
                    call,
                    variableTypes,
                    springKafka,
                    kafkaClient);
            if (producer == null) {
                continue;
            }
            ResolvedValue topic = producer.defaultTopic()
                    ? configuredProperty(
                    "spring.kafka.template.default-topic",
                    context)
                    : resolve(
                    producer.topic(),
                    ast.stringConstants().at(call),
                    configuredFields,
                    variableTypes,
                    context);
            String eventType = eventType(producer.event(), variableTypes);
            String symbolKey =
                    callSiteKey(unit, call, "kafka-producer");
            AnalyzedEvidence callEvidence = evidence(
                    file,
                    ast.line(call, true),
                    ast.line(call, false),
                    topic.resolved() ? 1.0 : 0.55,
                    "kafka-producer:" + symbolKey)
                    .withInputs(topic.inputs())
                    .withInputs(List.of(context.input(SpringConfigurationFileAnalyzer.PROPERTY,
                            KafkaClusterNamespace.BOOTSTRAP_SERVERS_PROPERTY)));
            facts.addNode(new AnalyzedNode(
                    NodeType.CODE_SYMBOL,
                    symbolKey,
                    RestAnalysisSupport.displayName(
                            qualifiedCallName(unit, call)),
                    AnalysisJson.object(linkedAttributes(
                            "kind", "KAFKA_PRODUCER",
                            "qualifiedName", qualifiedCallName(unit, call),
                            "client", producer.client(),
                            "topic", topic.value(),
                            "topicResolved", topic.resolved(),
                            "eventClass", eventType,
                            "owningServiceId", file.serviceId().toString())),
                    callEvidence));
            addKafkaFacts(
                    RelationType.PRODUCES_EVENT,
                    symbolKey,
                    topic,
                    eventType,
                    ResolvedValue.unresolved(""),
                    producer.client(),
                    file.serviceId().toString(),
                    clusterNamespace,
                    callEvidence,
                    facts);
        }
    }
}
