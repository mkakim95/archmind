package kz.kazdream.archmind.source.infrastructure.gitea;

import kz.kazdream.archmind.source.application.port.in.PushWebhookUseCase;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.web.PushWebhookResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/gitea/webhooks")
public class GiteaWebhookController {

    private final GiteaWebhookSignatureVerifier signatureVerifier;
    private final PushWebhookUseCase webhook;

    public GiteaWebhookController(
            GiteaWebhookSignatureVerifier signatureVerifier,
            PushWebhookUseCase webhook) {
        this.signatureVerifier = signatureVerifier;
        this.webhook = webhook;
    }

    @PostMapping(path = "/push", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PushWebhookResponse> push(
            @RequestHeader(name = "X-Gitea-Signature", required = false) String giteaSignature,
            @RequestHeader(name = "X-Hub-Signature-256", required = false) String hubSignature,
            @RequestHeader(name = "X-Gitea-Event", required = false) String eventType,
            @RequestHeader(name = "X-Gitea-Hook-ID", required = false) String webhookId,
            @RequestHeader(name = "X-Gitea-Delivery", required = false) String deliveryId,
            @RequestBody String payload) {
        signatureVerifier.verify(giteaSignature, hubSignature, payload);
        var result = webhook.receive(
                SourceProvider.GITEA,
                eventType,
                new SourceDeliveryContext(webhookId, deliveryId),
                payload);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(PushWebhookResponse.from(result));
    }
}
