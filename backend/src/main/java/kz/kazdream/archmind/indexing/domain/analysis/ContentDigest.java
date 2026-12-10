package kz.kazdream.archmind.indexing.domain.analysis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * The content digest every stable key, fingerprint, and change check in indexing is built from.
 *
 * <p>Provenance only holds if a given piece of content always yields the same identifier, so the
 * algorithm and its encoding live in one place rather than being restated wherever a hash is
 * needed.
 */
public final class ContentDigest {

    private ContentDigest() {}

    public static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
