package kz.kazdream.archmind.source.infrastructure.gitlab;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import kz.kazdream.archmind.source.infrastructure.web.WebhookAuthenticationException;
import org.springframework.stereotype.Component;

@Component
public class GitLabWebhookSecretVerifier {

    private final byte[] configuredSecret;

    public GitLabWebhookSecretVerifier(GitLabProperties properties) {
        this.configuredSecret = properties.webhookSecret().getBytes(StandardCharsets.UTF_8);
    }

    public void verify(String suppliedToken) {
        if (configuredSecret.length == 0) {
            throw new WebhookAuthenticationException(
                    "GITLAB_WEBHOOK_NOT_CONFIGURED",
                    "GitLab webhook authentication is not configured",
                    true);
        }
        byte[] supplied = suppliedToken == null
                ? new byte[0]
                : suppliedToken.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(configuredSecret, supplied)) {
            throw new WebhookAuthenticationException(
                    "INVALID_GITLAB_WEBHOOK_TOKEN",
                    "GitLab webhook authentication failed",
                    false);
        }
    }
}
