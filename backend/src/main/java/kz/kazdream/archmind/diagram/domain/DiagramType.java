package kz.kazdream.archmind.diagram.domain;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import kz.kazdream.archmind.knowledge.domain.RelationType;

public enum DiagramType {
    AUTO(EnumSet.allOf(RelationType.class)),
    REST(EnumSet.of(RelationType.EXPOSES_API, RelationType.CALLS_HTTP)),
    KAFKA(EnumSet.of(RelationType.PRODUCES_EVENT, RelationType.CONSUMES_EVENT)),
    DATA(EnumSet.of(
            RelationType.READS_TABLE,
            RelationType.WRITES_TABLE,
            RelationType.REFERENCES_TABLE)),
    COMBINED(EnumSet.allOf(RelationType.class));

    private static final Set<String> REST_TERMS = Set.of(
            "api", "endpoint", "http", "rest", "апи", "эндпоинт");
    private static final Set<String> KAFKA_TERMS = Set.of(
            "consumer", "event", "kafka", "producer", "topic",
            "кафка", "событ", "топик");
    private static final Set<String> DATA_TERMS = Set.of(
            "clickhouse", "database", "db", "jdbc", "postgres", "sql", "table",
            "баз", "таблиц");

    private final Set<RelationType> relationTypes;

    DiagramType(Set<RelationType> relationTypes) {
        this.relationTypes = Set.copyOf(relationTypes);
    }

    public Set<RelationType> relationTypes() {
        return relationTypes;
    }

    public static DiagramType resolve(DiagramType requested, String question) {
        if (requested != null && requested != AUTO) {
            return requested;
        }
        String normalized = question == null ? "" : question.toLowerCase(Locale.ROOT);
        boolean rest = containsAny(normalized, REST_TERMS);
        boolean kafka = containsAny(normalized, KAFKA_TERMS);
        boolean data = containsAny(normalized, DATA_TERMS);
        int matches = (rest ? 1 : 0) + (kafka ? 1 : 0) + (data ? 1 : 0);
        if (matches != 1) {
            return COMBINED;
        }
        return rest ? REST : kafka ? KAFKA : DATA;
    }

    private static boolean containsAny(String value, Set<String> terms) {
        return terms.stream().anyMatch(value::contains);
    }
}
