package kz.kazdream.archmind.retrieval.application;

public record StructuredFactIntent(Kind kind, String identifier, String language, String contractFormat) {

    public StructuredFactIntent(Kind kind, String identifier) {
        this(kind, identifier, "en", null);
    }

    public enum Kind {
        MESSAGE_OPERATION,
        KAFKA_CONSUMER,
        KAFKA_PRODUCER,
        TABLE_READER,
        TABLE_WRITER,
        API_EXPOSURE,
        API_CALLER
    }
}
