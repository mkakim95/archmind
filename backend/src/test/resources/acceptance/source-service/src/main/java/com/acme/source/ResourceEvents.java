package com.acme.source;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;

class ResourceEvents {

    private final KafkaTemplate<String, ResourceChangedEvent> kafka;

    @Value("${messaging.changed-topic}")
    private String changedTopic;

    ResourceEvents(KafkaTemplate<String, ResourceChangedEvent> kafka) {
        this.kafka = kafka;
    }

    void publish(ResourceChangedEvent event) {
        kafka.send(changedTopic, event);
        kafka.send("resource.audit", event);
    }
}

record ResourceChangedEvent(String resourceId, String referenceId) {}
