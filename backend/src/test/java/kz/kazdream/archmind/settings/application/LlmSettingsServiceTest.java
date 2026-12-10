package kz.kazdream.archmind.settings.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Base64;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderAdapter;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderPrompt;
import kz.kazdream.archmind.settings.application.port.out.LlmSettingsStore;
import kz.kazdream.archmind.settings.application.port.out.StoredLlmSettings;
import kz.kazdream.archmind.settings.domain.LlmSettingsStatus;
import kz.kazdream.archmind.settings.infrastructure.provider.DefaultLlmProviderCatalog;
import kz.kazdream.archmind.settings.infrastructure.security.AesGcmLlmSecretCipher;
import kz.kazdream.archmind.settings.infrastructure.security.LlmSettingsSecurityProperties;
import kz.kazdream.archmind.settings.infrastructure.security.ProviderEndpointPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class LlmSettingsServiceTest {

    private InMemoryStore store;
    private LlmSettingsService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryStore();
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        LlmSettingsSecurityProperties security =
                new LlmSettingsSecurityProperties(key, "admin", "", false);
        service = new LlmSettingsService(
                store,
                DefaultLlmProviderCatalog.builtIn(),
                new AesGcmLlmSecretCipher(new ObjectMapper(), security),
                new ProviderEndpointPolicy(security),
                security,
                new ObjectMapper(),
                List.of(new FixtureAdapter(LlmApiProtocol.OPENAI_CHAT_COMPLETIONS)));
    }

    @Test
    void savesEncryptedCredentialsAndAppliesTheConfigurationWithoutRestart() {
        var saved = service.save(openAiCommand(
                0,
                Map.of("apiKey", "unmistakable-openai-secret-882"),
                Set.of()));

        assertThat(saved.status()).isEqualTo(LlmSettingsStatus.READY);
        assertThat(saved.configuredSecretKeys()).containsExactly("apiKey");
        assertThat(saved.values()).doesNotContainKey("apiKey");
        assertThat(store.value.encryptedSecrets())
                .isNotBlank()
                .doesNotContain("unmistakable-openai-secret-882");
        assertThat(service.active()).hasValueSatisfying(active -> {
            assertThat(active.provider().id()).isEqualTo("openai");
            assertThat(active.text("model")).isEqualTo("gpt-test");
            assertThat(active.secret("apiKey")).isEqualTo("unmistakable-openai-secret-882");
        });
    }

    @Test
    void blankSecretKeepsTheExistingCredentialAndExplicitClearIsRejectedWhileEnabled() {
        service.save(openAiCommand(
                0,
                Map.of("apiKey", "unmistakable-openai-secret-882"),
                Set.of()));
        String encrypted = store.value.encryptedSecrets();

        service.save(openAiCommand(1, Map.of(), Set.of()));

        assertThat(store.value.encryptedSecrets()).isEqualTo(encrypted);
        assertThatThrownBy(() -> service.save(openAiCommand(2, Map.of(), Set.of("apiKey"))))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(exception -> assertThat(((LlmSettingsException) exception).fieldErrors())
                        .containsKey("apiKey"));
    }

    @Test
    void validatesProviderEndpointsAndRequiresExplicitExternalDataConsent() {
        LlmSettingsCommand noConsent = new LlmSettingsCommand(
                0,
                true,
                "openai",
                Map.of("baseUrl", "https://api.openai.com/v1", "model", "gpt-test"),
                Map.of("apiKey", "secret-value"),
                Set.of());

        assertThatThrownBy(() -> service.save(noConsent))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(exception -> assertThat(((LlmSettingsException) exception).fieldErrors())
                        .containsKey("externalDataSharingAccepted"));

        LlmSettingsCommand unapprovedEndpoint = new LlmSettingsCommand(
                0,
                true,
                "custom-openai-compatible",
                Map.of(
                        "baseUrl", "https://attacker.example/v1",
                        "model", "model",
                        "externalDataSharingAccepted", true),
                Map.of(),
                Set.of());
        assertThatThrownBy(() -> service.save(unapprovedEndpoint))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(exception -> assertThat(((LlmSettingsException) exception).fieldErrors())
                        .containsKey("baseUrl"));
    }

    @Test
    void localModelConsentIsRequiredOnlyWhenTheEndpointIsNotLiteralLoopback() {
        LlmSettingsCommand loopback = new LlmSettingsCommand(
                0,
                true,
                "ollama",
                Map.of(
                        "baseUrl", "http://localhost:11434",
                        "model", "qwen:test",
                        "externalDataSharingAccepted", false),
                Map.of(),
                Set.of());
        var saved = service.save(loopback);
        assertThat(saved.status()).isEqualTo(LlmSettingsStatus.READY);
        assertThat(saved.values()).containsEntry("contextWindowTokens", 32768);

        store = new InMemoryStore();
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        LlmSettingsSecurityProperties security =
                new LlmSettingsSecurityProperties(
                        key, "admin", "http://ollama:11434", false);
        service = new LlmSettingsService(
                store,
                DefaultLlmProviderCatalog.builtIn(),
                new AesGcmLlmSecretCipher(new ObjectMapper(), security),
                new ProviderEndpointPolicy(security),
                security,
                new ObjectMapper(),
                List.of(new FixtureAdapter(LlmApiProtocol.OLLAMA_CHAT)));
        LlmSettingsCommand remote = new LlmSettingsCommand(
                0,
                true,
                "ollama",
                Map.of(
                        "baseUrl", "http://ollama:11434",
                        "model", "qwen:test",
                        "externalDataSharingAccepted", false),
                Map.of(),
                Set.of());

        assertThatThrownBy(() -> service.save(remote))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> assertThat(((LlmSettingsException) error).fieldErrors())
                        .containsKey("externalDataSharingAccepted"));
    }

    @Test
    void appliesTheOllamaContextWindowDefaultToSettingsSavedBeforeTheFieldExisted() {
        store.value = new StoredLlmSettings(
                "ollama",
                true,
                Map.of(
                        "baseUrl", "http://localhost:11434",
                        "model", "gemma3:4b",
                        "externalDataSharingAccepted", false,
                        "outputFormat", "JSON_SCHEMA",
                        "timeoutSeconds", 120,
                        "maxAttempts", 2,
                        "maxOutputTokens", 2000),
                null,
                Set.of(),
                2,
                Instant.now());

        assertThat(service.active()).hasValueSatisfying(active ->
                assertThat(active.integer("contextWindowTokens")).isEqualTo(32768));
    }

    @Test
    void dropsTheRetiredAnthropicTokenParameterFromPreviouslySavedSettings() {
        store.value = new StoredLlmSettings(
                "anthropic",
                true,
                Map.ofEntries(
                        Map.entry("baseUrl", "https://api.anthropic.com"),
                        Map.entry("model", "claude-model-id"),
                        Map.entry("externalDataSharingAccepted", true),
                        Map.entry("outputFormat", "PROMPT_ONLY"),
                        Map.entry("anthropicVersion", "2023-06-01"),
                        Map.entry("tokenLimitParameter", "MAX_TOKENS"),
                        Map.entry("timeoutSeconds", 30),
                        Map.entry("maxAttempts", 2),
                        Map.entry("maxOutputTokens", 2000)),
                null,
                Set.of(),
                2,
                Instant.now());

        assertThat(service.active()).hasValueSatisfying(active -> {
            assertThat(active.provider().id()).isEqualTo("anthropic");
            assertThat(active.values()).doesNotContainKey("tokenLimitParameter");
        });
    }

    @Test
    void testsInferenceAndDiscoversModelsUsingTheSelectedAdapter() {
        LlmSettingsCommand command = openAiCommand(
                0,
                Map.of("apiKey", "unmistakable-openai-secret-882"),
                Set.of());

        assertThat(service.test(command).ok()).isTrue();
        assertThat(service.discoverModels(command).models())
                .containsExactly("model-a", "model-b");
    }

    @Test
    void rejectsAConnectionTestResponseThatDoesNotSatisfyTheProbeSchema() {
        service = serviceWith(new FixtureAdapter(
                LlmApiProtocol.OPENAI_CHAT_COMPLETIONS,
                "{\"ok\":false}"));

        assertThatThrownBy(() -> service.test(openAiCommand(
                        0,
                        Map.of("apiKey", "unmistakable-openai-secret-882"),
                        Set.of())))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> assertThat(((LlmSettingsException) error).code())
                        .isEqualTo("LLM_CONNECTION_FAILED"));
    }

    @Test
    void refusesToReuseAStoredCredentialFromAStaleDraft() {
        service.save(openAiCommand(
                0,
                Map.of("apiKey", "unmistakable-openai-secret-882"),
                Set.of()));

        assertThatThrownBy(() -> service.test(openAiCommand(0, Map.of(), Set.of())))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> assertThat(((LlmSettingsException) error).code())
                        .isEqualTo("LLM_SETTINGS_CHANGED"));
    }

    @Test
    void commandStringRepresentationNeverContainsPlaintextCredentials() {
        LlmSettingsCommand command = openAiCommand(
                0,
                Map.of("apiKey", "unmistakable-openai-secret-882"),
                Set.of());

        assertThat(command.toString())
                .contains("secrets=<redacted>")
                .doesNotContain("unmistakable-openai-secret-882");
    }

    @Test
    void reportsAnUnreadableRotatedSecretAndAllowsReplacingEveryCredential() {
        service.save(openAiCommand(
                0,
                Map.of("apiKey", "old-provider-secret"),
                Set.of()));
        byte[] rotatedKey = new byte[32];
        Arrays.fill(rotatedKey, (byte) 7);
        String encodedKey = Base64.getEncoder().encodeToString(rotatedKey);
        LlmSettingsSecurityProperties rotatedSecurity =
                new LlmSettingsSecurityProperties(encodedKey, "admin", "", false);
        service = new LlmSettingsService(
                store,
                DefaultLlmProviderCatalog.builtIn(),
                new AesGcmLlmSecretCipher(new ObjectMapper(), rotatedSecurity),
                new ProviderEndpointPolicy(rotatedSecurity),
                rotatedSecurity,
                new ObjectMapper(),
                List.of(new FixtureAdapter(LlmApiProtocol.OPENAI_CHAT_COMPLETIONS)));

        assertThat(service.view().status()).isEqualTo(LlmSettingsStatus.SECRET_UNAVAILABLE);

        service.save(openAiCommand(
                1,
                Map.of("apiKey", "replacement-provider-secret"),
                Set.of()));
        assertThat(service.active()).hasValueSatisfying(active ->
                assertThat(active.secret("apiKey")).isEqualTo("replacement-provider-secret"));
    }

    private LlmSettingsService serviceWith(LlmProviderAdapter adapter) {
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        LlmSettingsSecurityProperties security =
                new LlmSettingsSecurityProperties(key, "admin", "", false);
        return new LlmSettingsService(
                store,
                DefaultLlmProviderCatalog.builtIn(),
                new AesGcmLlmSecretCipher(new ObjectMapper(), security),
                new ProviderEndpointPolicy(security),
                security,
                new ObjectMapper(),
                List.of(adapter));
    }

    private static LlmSettingsCommand openAiCommand(
            long version,
            Map<String, String> secrets,
            Set<String> clear) {
        return new LlmSettingsCommand(
                version,
                true,
                "openai",
                Map.of(
                        "baseUrl", "https://api.openai.com/v1",
                        "model", "gpt-test",
                        "externalDataSharingAccepted", true),
                secrets,
                clear);
    }

    private static final class InMemoryStore implements LlmSettingsStore {

        private StoredLlmSettings value;

        @Override
        public Optional<StoredLlmSettings> load() {
            return Optional.ofNullable(value);
        }

        @Override
        public StoredLlmSettings save(StoredLlmSettings settings, long expectedVersion) {
            long actualVersion = value == null ? 0 : value.version();
            if (actualVersion != expectedVersion) {
                throw new LlmSettingsException(
                        "LLM_SETTINGS_CHANGED", 409, "settings changed");
            }
            value = new StoredLlmSettings(
                    settings.providerId(),
                    settings.enabled(),
                    settings.values(),
                    settings.encryptedSecrets(),
                    settings.secretKeys(),
                    actualVersion + 1,
                    Instant.now());
            return value;
        }
    }

    private record FixtureAdapter(
            LlmApiProtocol protocol,
            String completion) implements LlmProviderAdapter {

        private FixtureAdapter(LlmApiProtocol protocol) {
            this(protocol, "{\"ok\":true}");
        }

        @Override
        public String complete(ResolvedLlmSettings settings, LlmProviderPrompt prompt) {
            return completion;
        }

        @Override
        public List<String> discoverModels(ResolvedLlmSettings settings) {
            return List.of("model-b", "model-a");
        }
    }
}
