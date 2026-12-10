package kz.kazdream.archmind.knowledge.domain;

/**
 * Canonical relationships supported by the MVP schema.
 */
public enum RelationType {
    CALLS_HTTP,
    PRODUCES_EVENT,
    CONSUMES_EVENT,
    READS_TABLE,
    WRITES_TABLE,
    REFERENCES_TABLE,
    EXPOSES_API
}
