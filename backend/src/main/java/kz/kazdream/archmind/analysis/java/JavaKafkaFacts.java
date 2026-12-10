package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotationExpression;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.simpleName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.linkedAttributes;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.configuredProperty;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.resolve;

import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.ResolvedValue;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedRelation;
import kz.kazdream.archmind.indexing.domain.analysis.NodeReference;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;

/** Kafka-specific call recognition and fact emission. */
final class JavaKafkaFacts {

    private static final Set<String> LISTENER_INFRASTRUCTURE_TYPES = Set.of(
            "ConsumerRecord", "ConsumerRecords", "Acknowledgment", "MessageHeaders", "Headers");

    private JavaKafkaFacts() {
    }

    static void addKafkaFacts(
            RelationType relationType,
            String symbolKey,
            ResolvedValue topic,
            String eventType,
            ResolvedValue group,
            String origin,
            String owningServiceId,
            String clusterNamespace,
            AnalyzedEvidence evidence,
            JavaAnalysisCollector facts) {
        String normalizedEvent = normalizeEvent(eventType);
        String eventIdentity = topic.resolved()
                ? normalizeTopic(topic.value())
                : "unresolved:" + evidence.fingerprint();
        if (normalizedEvent != null) {
            facts.addNode(new AnalyzedNode(
                    NodeType.KAFKA_EVENT,
                    RestAnalysisSupport.boundedKey("kafka-event:", eventIdentity + ":" + normalizedEvent),
                    RestAnalysisSupport.displayName(normalizedEvent),
                    AnalysisJson.object(linkedAttributes(
                            "eventClass", normalizedEvent,
                            "topic", topic.resolved() ? normalizeTopic(topic.value()) : null,
                            "topicResolved", topic.resolved(),
                            "origin", origin,
                            "owningServiceId", owningServiceId)),
                    evidence));
        }
        if (!topic.resolved()) {
            return;
        }
        String normalizedTopic = normalizeTopic(topic.value());
        String topicKey = RestAnalysisSupport.boundedKey("kafka-topic:", normalizedTopic);
        facts.addNode(new AnalyzedNode(
                NodeType.KAFKA_TOPIC,
                topicKey,
                RestAnalysisSupport.displayName(normalizedTopic),
                AnalysisJson.object(linkedAttributes(
                        "topic", normalizedTopic,
                        "resolved", true,
                        "clusterNamespace", clusterNamespace,
                        "origin", origin,
                        "owningServiceId", owningServiceId)),
                evidence));
        facts.addRelation(new AnalyzedRelation(
                relationType,
                RestAnalysisSupport.boundedKey(
                        relationType == RelationType.PRODUCES_EVENT ? "produces:" : "consumes:",
                        symbolKey + "->" + topicKey),
                new NodeReference(NodeType.CODE_SYMBOL, symbolKey),
                new NodeReference(NodeType.KAFKA_TOPIC, topicKey),
                AnalysisJson.object(linkedAttributes(
                        "topic", normalizedTopic,
                        "eventClass", normalizedEvent,
                        "consumerGroup", group.resolved() ? group.value() : null,
                        "origin", origin,
                        "verified", true)),
                evidence));
    }

    static ProducerCall producerCall(
            MethodCallExpr call,
            Map<String, String> variableTypes,
            boolean springKafka,
            boolean kafkaClient) {
        String scope = call.getScope()
                .map(JavaAstExtractionContext::scopeVariable)
                .orElse("");
        String type = simpleName(variableTypes.get(scope));
        if (springKafka && (type.equals("KafkaTemplate") || type.equals("KafkaOperations"))) {
            if (call.getNameAsString().equals("sendDefault") && !call.getArguments().isEmpty()) {
                return new ProducerCall(null, call.getArgument(call.getArguments().size() - 1), "SPRING_KAFKA", true);
            }
            if (call.getNameAsString().equals("send") && call.getArguments().size() >= 2) {
                return new ProducerCall(
                        call.getArgument(0), call.getArgument(call.getArguments().size() - 1),
                        "SPRING_KAFKA", false);
            }
        }
        if (kafkaClient && type.equals("Producer") && call.getNameAsString().equals("send")
                && !call.getArguments().isEmpty() && call.getArgument(0).isObjectCreationExpr()) {
            ObjectCreationExpr record = call.getArgument(0).asObjectCreationExpr();
            if (simpleName(record.getTypeAsString()).equals("ProducerRecord") && record.getArguments().size() >= 2) {
                return new ProducerCall(
                        record.getArgument(0), record.getArgument(record.getArguments().size() - 1),
                        "KAFKA_CLIENT", false);
            }
        }
        return null;
    }

    static String listenerEventType(MethodDeclaration method) {
        return method.getParameters().stream()
                .map(parameter -> parameter.getType().asString())
                .filter(type -> !LISTENER_INFRASTRUCTURE_TYPES.contains(simpleName(type)))
                .findFirst()
                .orElse(null);
    }

    static ResolvedValue listenerGroup(
            AnnotationExpr listener,
            Map<String, String> constants,
            Map<String, ResolvedValue> configuredFields,
            Map<String, String> variableTypes,
            RepositoryAnalysisContext context) {
        Optional<Expression> explicit = annotationExpression(listener, "groupId");
        if (explicit.isPresent()) {
            return resolve(explicit.get(), constants, configuredFields, variableTypes, context);
        }
        boolean idIsGroup = annotationExpression(listener, "idIsGroup")
                .map(Expression::toString)
                .map(value -> !"false".equals(value))
                .orElse(true);
        if (idIsGroup) {
            Optional<Expression> id = annotationExpression(listener, "id");
            if (id.isPresent()) {
                return resolve(id.get(), constants, configuredFields, variableTypes, context);
            }
        }
        return configuredProperty("spring.kafka.consumer.group-id", context);
    }

    static String eventType(Expression expression, Map<String, String> variableTypes) {
        if (expression instanceof NameExpr name) {
            return variableTypes.get(name.getNameAsString());
        }
        if (expression instanceof ObjectCreationExpr creation) {
            return creation.getTypeAsString();
        }
        if (expression instanceof StringLiteralExpr || expression instanceof TextBlockLiteralExpr) {
            return "String";
        }
        if (expression instanceof CastExpr cast) {
            return cast.getType().asString();
        }
        return null;
    }

    private static String normalizeTopic(String value) {
        return value.strip();
    }

    private static String normalizeEvent(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip().replace(".class", "");
        int generic = normalized.indexOf('<');
        return generic < 0 ? normalized : normalized.substring(0, generic);
    }

    record ProducerCall(Expression topic, Expression event, String client, boolean defaultTopic) {
    }
}
