package fixtures;

import org.springframework.kafka.annotation.KafkaListener;

class OrderConsumerFixture {

    @KafkaListener(
            topics = "${messaging.orders-topic}",
            groupId = "${messaging.orders-group}")
    void consume(OrderCreatedEvent event) {}

    @KafkaListener(topicPattern = "orders\\..*", groupId = "pattern-reader")
    void consumePattern(OrderCreatedEvent event) {}
}

record OrderCreatedEvent(String orderId) {}
