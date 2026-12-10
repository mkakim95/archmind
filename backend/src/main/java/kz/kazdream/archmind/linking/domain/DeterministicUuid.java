package kz.kazdream.archmind.linking.domain;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** RFC 4122 name-based UUID version 5. */
public final class DeterministicUuid {

    public static final UUID RESOURCE_NAMESPACE = UUID.fromString("268c70d5-2414-5101-8ac9-60f12f27b873");
    public static final UUID INTERACTION_NAMESPACE = UUID.fromString("f3d96ee2-905d-5be9-9d37-74516853273f");
    public static final UUID PATH_NAMESPACE = UUID.fromString("d129aa2f-a4b8-5c0a-b36f-2231c21d20f6");

    private DeterministicUuid() {}

    public static UUID v5(UUID namespace, String name) {
        if (namespace == null || name == null) {
            throw new IllegalArgumentException("namespace and name are required");
        }
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            ByteBuffer namespaceBytes = ByteBuffer.allocate(16)
                    .putLong(namespace.getMostSignificantBits())
                    .putLong(namespace.getLeastSignificantBits());
            sha1.update(namespaceBytes.array());
            byte[] digest = sha1.digest(name.getBytes(StandardCharsets.UTF_8));
            digest[6] = (byte) ((digest[6] & 0x0f) | 0x50);
            digest[8] = (byte) ((digest[8] & 0x3f) | 0x80);
            ByteBuffer value = ByteBuffer.wrap(digest, 0, 16);
            return new UUID(value.getLong(), value.getLong());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-1 is unavailable", exception);
        }
    }
}
