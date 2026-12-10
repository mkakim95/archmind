package kz.kazdream.archmind.source.application;

public record PushWebhookResult(Status status, String reason, String stableIdentity) {

    public enum Status {
        ACCEPTED,
        IGNORED
    }

    public static PushWebhookResult accepted(String stableIdentity) {
        return new PushWebhookResult(Status.ACCEPTED, null, stableIdentity);
    }

    public static PushWebhookResult ignored(String reason) {
        return new PushWebhookResult(Status.IGNORED, reason, null);
    }
}
