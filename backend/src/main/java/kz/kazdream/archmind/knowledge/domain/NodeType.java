package kz.kazdream.archmind.knowledge.domain;

/**
 * Canonical architecture fact types supported by the MVP schema.
 */
public enum NodeType {
    SERVICE,
    API_ENDPOINT,
    KAFKA_TOPIC,
    KAFKA_EVENT,
    DATABASE,
    DATABASE_TABLE,
    CODE_SYMBOL
}
