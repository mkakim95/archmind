package kz.kazdream.archmind.settings.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import kz.kazdream.archmind.settings.application.LlmSettingsException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class AesGcmLlmSecretCipherTest {

    @Test
    void encryptsWithRandomNoncesAndRoundTripsWithoutExposingPlaintext() {
        String encodedKey = Base64.getEncoder().encodeToString(key());
        AesGcmLlmSecretCipher cipher =
                new AesGcmLlmSecretCipher(new ObjectMapper(), encodedKey, new SecureRandom());
        Map<String, String> secrets = Map.of("apiKey", "unmistakable-provider-secret-647");

        String first = cipher.encrypt(secrets);
        String second = cipher.encrypt(secrets);

        assertThat(first)
                .isNotEqualTo(second)
                .doesNotContain("unmistakable-provider-secret-647");
        assertThat(cipher.decrypt(first)).isEqualTo(secrets);
        assertThat(cipher.decrypt(second)).isEqualTo(secrets);
    }

    @Test
    void refusesSecretPersistenceWhenTheServerKeyIsMissing() {
        AesGcmLlmSecretCipher cipher =
                new AesGcmLlmSecretCipher(new ObjectMapper(), "", new SecureRandom());

        assertThat(cipher.available()).isFalse();
        assertThatThrownBy(() -> cipher.encrypt(Map.of("apiKey", "secret")))
                .isInstanceOf(LlmSettingsException.class)
                .hasMessageContaining("ARCHMIND_SETTINGS_ENCRYPTION_KEY");
    }

    @Test
    void rejectsTamperedCiphertextWithoutReturningItsContents() {
        String encodedKey = Base64.getEncoder().encodeToString(key());
        AesGcmLlmSecretCipher cipher =
                new AesGcmLlmSecretCipher(new ObjectMapper(), encodedKey, new SecureRandom());
        String encrypted = cipher.encrypt(Map.of("apiKey", "secret"));
        byte[] decoded = Base64.getDecoder().decode(encrypted);
        decoded[decoded.length - 1] ^= 1;

        assertThatThrownBy(() -> cipher.decrypt(Base64.getEncoder().encodeToString(decoded)))
                .isInstanceOf(LlmSettingsException.class)
                .hasMessage("The configured LLM credential is unavailable")
                .hasMessageNotContaining("secret");
    }

    private static byte[] key() {
        byte[] key = new byte[32];
        for (int index = 0; index < key.length; index++) {
            key[index] = (byte) (index + 1);
        }
        return key;
    }
}

