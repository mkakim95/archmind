package kz.kazdream.archmind.source.infrastructure.web;

import kz.kazdream.archmind.source.application.PushWebhookResult;

public record PushWebhookResponse(String status, String reason, String stableIdentity) {

    public static PushWebhookResponse from(PushWebhookResult result) {
        return new PushWebhookResponse(
                result.status().name(), result.reason(), result.stableIdentity());
    }
}
