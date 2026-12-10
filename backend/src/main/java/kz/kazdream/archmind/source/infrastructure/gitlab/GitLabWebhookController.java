package kz.kazdream.archmind.source.infrastructure.gitlab;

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
@RequestMapping("/api/gitlab/webhooks")
public class GitLabWebhookController {

    private final GitLabWebhookSecretVerifier secretVerifier;
    private final PushWebhookUseCase webhook;

    public GitLabWebhookController(
            GitLabWebhookSecretVerifier secretVerifier,
            PushWebhookUseCase webhook) {
        this.secretVerifier = secretVerifier;
        this.webhook = webhook;
    }

    @PostMapping(path = "/push", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PushWebhookResponse> push(
            @RequestHeader(name = "X-Gitlab-Token", required = false) String token,
            @RequestHeader(name = "X-Gitlab-Event", required = false) String eventType,
            @RequestHeader(name = "X-Gitlab-Webhook-UUID", required = false) String webhookId,
            @RequestHeader(name = "X-Gitlab-Event-UUID", required = false) String eventId,
            @RequestBody String payload) {
        secretVerifier.verify(token);
        var result = webhook.receive(
                SourceProvider.GITLAB,
                eventType,
                new SourceDeliveryContext(webhookId, eventId),
                payload);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(PushWebhookResponse.from(result));
    }
}
