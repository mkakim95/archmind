package kz.kazdream.archmind.retrieval.application;

public record StructuredFactIntent(Kind kind, String identifier) {

    public enum Kind {
        KAFKA_CONSUMER,
        KAFKA_PRODUCER,
        TABLE_READER,
        TABLE_WRITER,
        API_EXPOSURE,
        API_CALLER
    }
}
