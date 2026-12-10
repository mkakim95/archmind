package com.acme.reporting;

import org.springframework.kafka.annotation.KafkaListener;

class ReportingEvents {

    @KafkaListener(
            topics = "${messaging.changed-topic}",
            groupId = "${messaging.consumer-group}")
    void consume(ResourceChangedEvent event) {}
}

record ResourceChangedEvent(String resourceId, String referenceId) {}
