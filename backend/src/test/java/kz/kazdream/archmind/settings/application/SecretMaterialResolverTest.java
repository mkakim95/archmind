package kz.kazdream.archmind.settings.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.application.port.out.StoredLlmSettings;
import kz.kazdream.archmind.settings.domain.LlmFieldKind;
import kz.kazdream.archmind.settings.domain.LlmProviderCapability;
import kz.kazdream.archmind.settings.domain.LlmProviderField;
import kz.kazdream.archmind.settings.infrastructure.security.AesGcmLlmSecretCipher;
import kz.kazdream.archmind.settings.infrastructure.security.LlmSettingsSecurityProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class SecretMaterialResolverTest {

    private static final LlmProviderDefinition PROVIDER = provider();

    private final AesGcmLlmSecretCipher cipher = cipher((byte) 0);
    private final SecretMaterialResolver resolver = new SecretMaterialResolver(cipher);

    @Test
    void keepsCiphertextUntouchedWhenBlankCredentialsMeanNoChange() {
        StoredLlmSettings current = stored(Map.of(
                "primaryKey", "existing-primary-secret",
                "secondaryKey", "existing-secondary-secret"));

        SecretMaterialResolver.SecretMaterial material = resolver.resolve(
                PROVIDER,
                command(Map.of("primaryKey", "   "), Set.of()),
                current,
                true);

        assertThat(material.encrypted()).isEqualTo(current.encryptedSecrets());
        assertThat(material.keys()).containsExactlyInAnyOrder("primaryKey", "secondaryKey");
    }

    @Test
    void mergesReplacementsWithRetainedEncryptedCredentials() {
        StoredLlmSettings current = stored(Map.of(
                "primaryKey", "old-primary-secret",
                "secondaryKey", "retained-secondary-secret"));

        SecretMaterialResolver.SecretMaterial material = resolver.resolve(
                PROVIDER,
                command(Map.of("primaryKey", "replacement-primary-secret"), Set.of()),
                current,
                true);

        assertThat(material.encrypted())
                .isNotEqualTo(current.encryptedSecrets())
                .doesNotContain("replacement-primary-secret")
                .doesNotContain("retained-secondary-secret");
        assertThat(resolver.decrypt(material)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "primaryKey", "replacement-primary-secret",
                "secondaryKey", "retained-secondary-secret"));
    }

    @Test
    void rejectsReplacingAndClearingTheSameCredential() {
        StoredLlmSettings current = stored(Map.of("primaryKey", "existing-primary-secret"));

        assertThatThrownBy(() -> resolver.resolve(
                        PROVIDER,
                        command(
                                Map.of("primaryKey", "replacement-primary-secret"),
                                Set.of("primaryKey")),
                        current,
                        true))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> assertThat(((LlmSettingsException) error).fieldErrors())
                        .containsKey("primaryKey"));
    }

    @Test
    void reportsEncryptedMaterialAsUnreadableAfterKeyRotation() {
        StoredLlmSettings current = stored(Map.of("primaryKey", "existing-primary-secret"));
        SecretMaterialResolver rotatedResolver =
                new SecretMaterialResolver(cipher((byte) 7));

        assertThat(rotatedResolver.readable(current)).isFalse();
    }

    private StoredLlmSettings stored(Map<String, String> secrets) {
        return new StoredLlmSettings(
                PROVIDER.id(),
                true,
                Map.of(),
                cipher.encrypt(secrets),
                secrets.keySet(),
                3,
                Instant.now());
    }

    private static LlmSettingsCommand command(
            Map<String, String> secrets,
            Set<String> clearSecretKeys) {
        return new LlmSettingsCommand(
                3,
                true,
                PROVIDER.id(),
                Map.of(),
                secrets,
                clearSecretKeys);
    }

    private static LlmProviderDefinition provider() {
        return new LlmProviderDefinition(
                "fixture-provider",
                LlmApiProtocol.OPENAI_CHAT_COMPLETIONS,
                new LlmProviderCapability(
                        "fixture-provider",
                        "Fixture provider",
                        "Fixture with independently replaceable credentials.",
                        "https://provider.example/docs",
                        List.of(
                                secretField("primaryKey", true),
                                secretField("secondaryKey", false))));
    }

    private static LlmProviderField secretField(String key, boolean required) {
        return new LlmProviderField(
                key,
                key,
                "Credential fixture",
                LlmFieldKind.PASSWORD,
                required,
                true,
                null,
                "",
                null,
                null,
                null,
                List.of(),
                List.of());
    }

    private static AesGcmLlmSecretCipher cipher(byte fill) {
        byte[] key = new byte[32];
        java.util.Arrays.fill(key, fill);
        LlmSettingsSecurityProperties security = new LlmSettingsSecurityProperties(
                Base64.getEncoder().encodeToString(key),
                "admin",
                "",
                false);
        return new AesGcmLlmSecretCipher(new ObjectMapper(), security);
    }
}
