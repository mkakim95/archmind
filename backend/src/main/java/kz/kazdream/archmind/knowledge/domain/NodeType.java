package kz.kazdream.archmind.knowledge.domain;

/**
 * Canonical architecture fact types supported by the MVP schema.
 */
public enum NodeType {
    SERVICE,
    API_ENDPOINT,
    KAFKA_TOPIC,
    KAFKA_EVENT,
    MESSAGE_OPERATION,
    DATABASE,
    DATABASE_TABLE,
    CODE_SYMBOL
}
