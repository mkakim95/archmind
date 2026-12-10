package kz.kazdream.archmind.settings.infrastructure.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import kz.kazdream.archmind.settings.application.LlmSettingsException;
import kz.kazdream.archmind.settings.application.port.out.LlmSecretCipher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Component
public final class AesGcmLlmSecretCipher implements LlmSecretCipher {

    private static final byte FORMAT_VERSION = 1;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final byte[] AAD =
            "archmind:llm-settings:credentials:v1".getBytes(StandardCharsets.UTF_8);

    private final ObjectMapper objectMapper;
    private final SecureRandom secureRandom;
    private final SecretKeySpec key;

    @Autowired
    public AesGcmLlmSecretCipher(
            ObjectMapper objectMapper,
            LlmSettingsSecurityProperties properties) {
        this(objectMapper, properties.encryptionKey(), new SecureRandom());
    }

    AesGcmLlmSecretCipher(
            ObjectMapper objectMapper,
            String encodedKey,
            SecureRandom secureRandom) {
        this.objectMapper = objectMapper;
        this.secureRandom = secureRandom;
        this.key = decodeKey(encodedKey);
    }

    @Override
    public boolean available() {
        return key != null;
    }

    @Override
    public String encrypt(Map<String, String> secrets) {
        if (secrets == null || secrets.isEmpty()) {
            return null;
        }
        requireKey();
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            secureRandom.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(AAD);
            byte[] plaintext = objectMapper.writeValueAsBytes(secrets);
            byte[] ciphertext = cipher.doFinal(plaintext);
            ByteBuffer packed = ByteBuffer.allocate(1 + nonce.length + ciphertext.length);
            packed.put(FORMAT_VERSION).put(nonce).put(ciphertext);
            return Base64.getEncoder().encodeToString(packed.array());
        } catch (GeneralSecurityException | JacksonException exception) {
            throw new LlmSettingsException(
                    "LLM_SECRET_ENCRYPTION_FAILED",
                    500,
                    "The LLM credential could not be encrypted",
                    Map.of(),
                    exception);
        }
    }

    @Override
    public Map<String, String> decrypt(String encryptedSecrets) {
        if (encryptedSecrets == null || encryptedSecrets.isBlank()) {
            return Map.of();
        }
        requireKey();
        try {
            byte[] packed = Base64.getDecoder().decode(encryptedSecrets);
            if (packed.length <= 1 + NONCE_BYTES || packed[0] != FORMAT_VERSION) {
                throw new GeneralSecurityException("unsupported encrypted credential format");
            }
            byte[] nonce = new byte[NONCE_BYTES];
            System.arraycopy(packed, 1, nonce, 0, nonce.length);
            byte[] ciphertext = new byte[packed.length - 1 - nonce.length];
            System.arraycopy(packed, 1 + nonce.length, ciphertext, 0, ciphertext.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(AAD);
            byte[] plaintext = cipher.doFinal(ciphertext);
            Map<String, String> values = objectMapper.readValue(
                    plaintext, new TypeReference<Map<String, String>>() {});
            return values == null ? Map.of() : Map.copyOf(values);
        } catch (GeneralSecurityException | IllegalArgumentException | JacksonException exception) {
            throw new LlmSettingsException(
                    "LLM_SECRET_DECRYPTION_FAILED",
                    503,
                    "The configured LLM credential is unavailable",
                    Map.of(),
                    exception);
        }
    }

    private void requireKey() {
        if (key == null) {
            throw new LlmSettingsException(
                    "LLM_SECRET_STORAGE_UNAVAILABLE",
                    503,
                    "Configure ARCHMIND_SETTINGS_ENCRYPTION_KEY before saving an API key");
        }
    }

    private static SecretKeySpec decodeKey(String encodedKey) {
        if (encodedKey == null || encodedKey.isBlank()) {
            return null;
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encodedKey.strip());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "archmind.settings.encryption-key must be base64 encoded", exception);
        }
        if (decoded.length != 32) {
            throw new IllegalArgumentException(
                    "archmind.settings.encryption-key must decode to exactly 32 bytes");
        }
        return new SecretKeySpec(decoded, "AES");
    }
}
