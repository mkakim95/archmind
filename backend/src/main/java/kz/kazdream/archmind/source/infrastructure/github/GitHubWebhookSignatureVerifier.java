package kz.kazdream.archmind.source.infrastructure.github;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import kz.kazdream.archmind.source.infrastructure.web.WebhookAuthenticationException;
import org.springframework.stereotype.Component;

/** Verifies the {@code X-Hub-Signature-256} HMAC GitHub attaches to every delivery. */
@Component
public class GitHubWebhookSignatureVerifier {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String PREFIX = "sha256=";

    private final byte[] configuredSecret;

    public GitHubWebhookSignatureVerifier(GitHubProperties properties) {
        this.configuredSecret = properties.webhookSecret().getBytes(StandardCharsets.UTF_8);
    }

    public void verify(String suppliedSignature, String payload) {
        if (configuredSecret.length == 0) {
            throw new WebhookAuthenticationException(
                    "GITHUB_WEBHOOK_NOT_CONFIGURED",
                    "GitHub webhook authentication is not configured",
                    true);
        }
        if (suppliedSignature == null || !suppliedSignature.startsWith(PREFIX)) {
            throw invalidSignature();
        }
        byte[] expected = sign(payload == null ? "" : payload);
        byte[] supplied;
        try {
            supplied = HexFormat.of().parseHex(suppliedSignature.substring(PREFIX.length()).trim());
        } catch (IllegalArgumentException exception) {
            throw invalidSignature();
        }
        if (!MessageDigest.isEqual(expected, supplied)) {
            throw invalidSignature();
        }
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(configuredSecret, ALGORITHM));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException("GitHub webhook signatures cannot be computed", exception);
        }
    }

    private static WebhookAuthenticationException invalidSignature() {
        return new WebhookAuthenticationException(
                "INVALID_GITHUB_WEBHOOK_SIGNATURE", "GitHub webhook authentication failed", false);
    }
}
