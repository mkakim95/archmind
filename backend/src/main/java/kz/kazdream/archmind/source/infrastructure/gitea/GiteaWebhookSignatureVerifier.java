package kz.kazdream.archmind.source.infrastructure.gitea;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import kz.kazdream.archmind.source.infrastructure.web.WebhookAuthenticationException;
import org.springframework.stereotype.Component;

/**
 * Verifies the HMAC-SHA256 signature Gitea attaches to every delivery in
 * {@code X-Gitea-Signature} (bare hex) or the compatible
 * {@code X-Hub-Signature-256} ({@code sha256=<hex>}) header.
 */
@Component
public class GiteaWebhookSignatureVerifier {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String HUB_PREFIX = "sha256=";

    private final byte[] configuredSecret;

    public GiteaWebhookSignatureVerifier(GiteaProperties properties) {
        this.configuredSecret = properties.webhookSecret().getBytes(StandardCharsets.UTF_8);
    }

    public void verify(String giteaSignature, String hubSignature, String payload) {
        if (configuredSecret.length == 0) {
            throw new WebhookAuthenticationException(
                    "GITEA_WEBHOOK_NOT_CONFIGURED",
                    "Gitea webhook authentication is not configured",
                    true);
        }
        byte[] supplied = parseSignature(giteaSignature, hubSignature);
        byte[] expected = sign(payload == null ? "" : payload);
        if (!MessageDigest.isEqual(expected, supplied)) {
            throw invalidSignature();
        }
    }

    private static byte[] parseSignature(String giteaSignature, String hubSignature) {
        String hex;
        if (giteaSignature != null && !giteaSignature.isBlank()) {
            String trimmed = giteaSignature.trim();
            hex = trimmed.startsWith(HUB_PREFIX) ? trimmed.substring(HUB_PREFIX.length()).trim() : trimmed;
        } else if (hubSignature != null && hubSignature.startsWith(HUB_PREFIX)) {
            hex = hubSignature.substring(HUB_PREFIX.length()).trim();
        } else {
            throw invalidSignature();
        }
        if (hex.isEmpty()) {
            throw invalidSignature();
        }
        try {
            return HexFormat.of().parseHex(hex);
        } catch (IllegalArgumentException exception) {
            throw invalidSignature();
        }
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(configuredSecret, ALGORITHM));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException("Gitea webhook signatures cannot be computed", exception);
        }
    }

    private static WebhookAuthenticationException invalidSignature() {
        return new WebhookAuthenticationException(
                "INVALID_GITEA_WEBHOOK_SIGNATURE", "Gitea webhook authentication failed", false);
    }
}
