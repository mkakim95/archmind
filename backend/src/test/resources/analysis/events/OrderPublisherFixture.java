package fixtures;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.kafka.core.KafkaTemplate;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;

@ConfigurationProperties(prefix = "messaging")
record MessagingProperties(String auditTopic) {}

class OrderPublisherFixture {
    private final KafkaTemplate<String, OrderCreatedEvent> kafkaTemplate;
    private final Producer<String, OrderCreatedEvent> producer;
    private final MessagingProperties properties;

    @Value("${messaging.orders-topic}")
    private String ordersTopic;

    OrderPublisherFixture(KafkaTemplate<String, OrderCreatedEvent> kafkaTemplate,
                          Producer<String, OrderCreatedEvent> producer,
                          MessagingProperties properties) {
        this.kafkaTemplate = kafkaTemplate;
        this.producer = producer;
        this.properties = properties;
    }

    void publish(OrderCreatedEvent event) {
        kafkaTemplate.send(ordersTopic, event);
        kafkaTemplate.send(properties.auditTopic(), event);
        kafkaTemplate.sendDefault(event);
        producer.send(new ProducerRecord<>("orders.raw", event));
    }

    void publishDynamic(String dynamicTopic, OrderCreatedEvent event) {
        kafkaTemplate.send(dynamicTopic, event);
    }
}

record OrderCreatedEvent(String orderId) {}
