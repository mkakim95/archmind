package kz.kazdream.archmind.retrieval.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MessageOperationIntentTest {

    @ParameterizedTest
    @CsvSource({
            "Какие сообщения приложение получает и по каким каналам?, RECEIVE",
            "Какие события получает приложение?, RECEIVE",
            "Какие каналы и сообщения объявлены в AsyncAPI?, ANY",
            "What messages are declared in the AsyncAPI contract?, ANY",
            "Which channels does the service send messages to?, SEND",
            "Какие сообщения сервис отправляет и по каким каналам?, SEND",
            "Какие сообщения приложение отправляет или получает и по каким каналам?, BOTH",
            "Which messages does the application receive and on which channels?, RECEIVE",
            "What messages does the service send?, SEND",
            "'What messages does the app send or receive, and through which channels?', BOTH"
    })
    void routesApplicationMessageInventoriesToTheRequestedDirection(String question, String direction) {
        var intent = RetrievalIntentRegistry.defaults().recognize(question);

        assertThat(intent.mode()).isEqualTo(RetrievalIntent.Mode.DIRECT_FACT);
        assertThat(intent.directFact().kind().name()).isEqualTo("MESSAGE_OPERATION");
        assertThat(intent.directFact().identifier()).isEqualTo(direction);
    }

    @ParameterizedTest
    @CsvSource({
            "Which service publishes to topic resource.changed?, KAFKA_PRODUCER",
            "Какие сервисы публикуют сообщения в Kafka?, GENERAL",
            "Какие сообщения приложение получает из очереди `resource.changed`?, GENERAL",
            "What messages does the application receive after a timeout?, FLOW_EXPLANATION"
    })
    void preservesOtherQuestionFamiliesAndSpecificFilters(String question, String expected) {
        var intent = RetrievalIntentRegistry.defaults().recognize(question);
        assertThat(intent.directFact() == null ? intent.mode().name() : intent.directFact().kind().name())
                .isEqualTo(expected);
    }
}
