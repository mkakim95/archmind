package kz.kazdream.archmind.retrieval.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SimpleFactIntentRecognizerTest {

    private final SimpleFactIntentRecognizer recognizer = new SimpleFactIntentRecognizer();

    @ParameterizedTest
    @CsvSource({
        "'Who consumes from topic resource.changed?', KAFKA_CONSUMER, resource.changed",
        "'Which service publishes to event resource.changed?', KAFKA_PRODUCER, resource.changed",
        "'Who reads from table sales.orders?', TABLE_READER, sales.orders",
        "'Which service writes to table sales.orders?', TABLE_WRITER, sales.orders",
        "'What service exposes the endpoint GET /api/orders?', API_EXPOSURE, 'GET /api/orders'",
        "'Which service calls the API GET /api/orders?', API_CALLER, 'GET /api/orders'"
    })
    void recognizesExactFactFamilies(
            String query, StructuredFactIntent.Kind expectedKind, String expectedIdentifier) {
        var intent = recognizer.recognize(query).orElseThrow();

        assertThat(intent.kind()).isEqualTo(expectedKind);
        assertThat(intent.identifier()).isEqualTo(expectedIdentifier);
    }
}
