package kz.kazdream.archmind.source.domain;

public record SourceDeliveryContext(String webhookId, String eventId) {

    public SourceDeliveryContext {
        webhookId = SourceValues.optionalHeader(webhookId);
        eventId = SourceValues.optionalHeader(eventId);
    }
}
