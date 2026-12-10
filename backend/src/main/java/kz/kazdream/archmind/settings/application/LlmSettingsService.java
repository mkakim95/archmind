package kz.kazdream.archmind.settings.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import kz.kazdream.archmind.settings.application.port.in.LlmSettingsUseCase;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderAdapter;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCallException;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCatalogPort;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderPrompt;
import kz.kazdream.archmind.settings.application.port.out.LlmSecretCipher;
import kz.kazdream.archmind.settings.application.port.out.LlmSettingsStore;
import kz.kazdream.archmind.settings.application.port.out.StoredLlmSettings;
import kz.kazdream.archmind.settings.domain.LlmConnectionTestResult;
import kz.kazdream.archmind.settings.domain.LlmModelList;
import kz.kazdream.archmind.settings.domain.LlmProviderCapability;
import kz.kazdream.archmind.settings.domain.LlmSettingsStatus;
import kz.kazdream.archmind.settings.domain.LlmSettingsView;
import kz.kazdream.archmind.settings.infrastructure.security.LlmSettingsSecurityProperties;
import kz.kazdream.archmind.settings.infrastructure.security.ProviderEndpointPolicy;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class LlmSettingsService implements LlmSettingsUseCase {

    private static final String TEST_SCHEMA = """
            {
              "type": "object",
              "properties": {"ok": {"type": "boolean"}},
              "required": ["ok"],
              "additionalProperties": false
            }
            """;

    private final LlmSettingsStore store;
    private final LlmProviderCatalogPort catalog;
    private final SettingsNormalizer settingsNormalizer;
    private final SecretMaterialResolver secretMaterialResolver;
    private final LlmSettingsSecurityProperties securityProperties;
    private final ObjectMapper objectMapper;
    private final Map<kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol,
            LlmProviderAdapter> adapters;

    public LlmSettingsService(
            LlmSettingsStore store,
            LlmProviderCatalogPort catalog,
            LlmSecretCipher secretCipher,
            ProviderEndpointPolicy endpointPolicy,
            LlmSettingsSecurityProperties securityProperties,
            ObjectMapper objectMapper,
            List<LlmProviderAdapter> adapters) {
        this.store = store;
        this.catalog = catalog;
        this.settingsNormalizer = new SettingsNormalizer(endpointPolicy);
        this.secretMaterialResolver = new SecretMaterialResolver(secretCipher);
        this.securityProperties = securityProperties;
        this.objectMapper = objectMapper;
        this.adapters = indexAdapters(adapters);
    }

    @Override
    public LlmSettingsView view() {
        return view(store.load().orElse(null));
    }

    @Override
    public LlmSettingsView save(LlmSettingsCommand command) {
        Optional<StoredLlmSettings> current = store.load();
        LlmProviderDefinition provider = provider(command.providerId());
        Map<String, Object> values =
                settingsNormalizer.normalize(provider, command.values(), command.enabled());
        SecretMaterialResolver.SecretMaterial secrets =
                secretMaterialResolver.resolve(
                        provider, command, current.orElse(null), command.enabled());
        StoredLlmSettings next = new StoredLlmSettings(
                provider.id(),
                command.enabled(),
                values,
                secrets.encrypted(),
                secrets.keys(),
                command.version() + 1,
                Instant.now());
        return view(store.save(next, command.version()));
    }

    @Override
    public LlmConnectionTestResult test(LlmSettingsCommand command) {
        long started = System.nanoTime();
        ResolvedLlmSettings settings = resolveDraft(command, false);
        LlmProviderPrompt prompt = new LlmProviderPrompt(
                "Return only JSON matching the supplied schema.",
                "Connection test. Return {\"ok\":true}. Schema:\n" + TEST_SCHEMA,
                TEST_SCHEMA,
                Math.min(128, settings.integer("maxOutputTokens")));
        try {
            String content = adapter(settings.provider()).complete(settings, prompt);
            if (content == null || content.isBlank()) {
                throw new LlmProviderCallException(
                        "The LLM provider returned an empty completion", false);
            }
            validateConnectionTestResponse(content);
            return new LlmConnectionTestResult(
                    true,
                    Duration.ofNanos(System.nanoTime() - started).toMillis(),
                    "Connection and model inference succeeded");
        } catch (LlmProviderCallException exception) {
            throw providerFailure(exception);
        }
    }

    private void validateConnectionTestResponse(String content) {
        try {
            JsonNode response = objectMapper.readTree(jsonContent(content));
            if (response == null
                    || !response.isObject()
                    || !response.path("ok").isBoolean()
                    || !response.path("ok").asBoolean()) {
                throw new LlmProviderCallException(
                        "The LLM provider did not satisfy the connection-test schema", false);
            }
        } catch (JacksonException exception) {
            throw new LlmProviderCallException(
                    "The LLM provider returned invalid connection-test output", false, exception);
        }
    }

    private static String jsonContent(String content) {
        String trimmed = content.strip();
        if (trimmed.startsWith("```")) {
            int firstLine = trimmed.indexOf('\n');
            int closing = trimmed.lastIndexOf("```");
            if (firstLine >= 0 && closing > firstLine) {
                return trimmed.substring(firstLine + 1, closing).strip();
            }
        }
        return trimmed;
    }

    @Override
    public LlmModelList discoverModels(LlmSettingsCommand command) {
        ResolvedLlmSettings settings = resolveDraft(command, true);
        try {
            List<String> models = adapter(settings.provider())
                    .discoverModels(settings)
                    .stream()
                    .filter(model -> model != null && !model.isBlank())
                    .map(String::strip)
                    .distinct()
                    .sorted(Comparator.naturalOrder())
                    .limit(1000)
                    .toList();
            return new LlmModelList(models);
        } catch (LlmProviderCallException exception) {
            throw providerFailure(exception);
        }
    }

    @Override
    public Optional<ResolvedLlmSettings> active() {
        return store.load()
                .filter(StoredLlmSettings::enabled)
                .map(this::resolveStored);
    }

    private LlmSettingsView view(StoredLlmSettings settings) {
        List<LlmProviderCapability> capabilities = catalog.providers().stream()
                .map(LlmProviderDefinition::capability)
                .toList();
        if (settings == null) {
            return new LlmSettingsView(
                    false,
                    false,
                    null,
                    Map.of(),
                    Set.of(),
                    LlmSettingsStatus.NOT_CONFIGURED,
                    0,
                    null,
                    secretMaterialResolver.available(),
                    securityProperties.writeProtection(),
                    capabilities);
        }
        LlmSettingsStatus status;
        if (!settings.enabled()) {
            status = LlmSettingsStatus.DISABLED;
        } else if (!settings.secretKeys().isEmpty() && !secretMaterialResolver.available()) {
            status = LlmSettingsStatus.SECRET_UNAVAILABLE;
        } else if (!settings.secretKeys().isEmpty()
                && !secretMaterialResolver.readable(settings)) {
            status = LlmSettingsStatus.SECRET_UNAVAILABLE;
        } else {
            status = LlmSettingsStatus.READY;
        }
        return new LlmSettingsView(
                true,
                settings.enabled(),
                settings.providerId(),
                settings.values(),
                settings.secretKeys(),
                status,
                settings.version(),
                settings.updatedAt(),
                secretMaterialResolver.available(),
                securityProperties.writeProtection(),
                capabilities);
    }

    private ResolvedLlmSettings resolveDraft(
            LlmSettingsCommand command,
            boolean allowMissingModel) {
        LlmProviderDefinition provider = provider(command.providerId());
        StoredLlmSettings current = currentAtVersion(command.version());
        Map<String, Object> values = settingsNormalizer.normalize(
                provider, command.values(), true, allowMissingModel ? Set.of("model") : Set.of());
        SecretMaterialResolver.SecretMaterial material =
                secretMaterialResolver.resolve(provider, command, current, true);
        Map<String, String> plaintext = secretMaterialResolver.decrypt(material);
        return new ResolvedLlmSettings(provider, values, plaintext);
    }

    private StoredLlmSettings currentAtVersion(long expectedVersion) {
        StoredLlmSettings current = store.load().orElse(null);
        long actualVersion = current == null ? 0 : current.version();
        if (actualVersion != expectedVersion) {
            throw new LlmSettingsException(
                    "LLM_SETTINGS_CHANGED",
                    409,
                    "The LLM settings changed in another session; reload before continuing");
        }
        return current;
    }

    private ResolvedLlmSettings resolveStored(StoredLlmSettings stored) {
        LlmProviderDefinition provider = provider(stored.providerId());
        Map<String, Object> values =
                settingsNormalizer.normalize(provider, stored.values(), true);
        Map<String, String> secrets = secretMaterialResolver.decrypt(stored);
        return new ResolvedLlmSettings(provider, values, secrets);
    }

    private LlmProviderDefinition provider(String providerId) {
        return catalog.find(providerId).orElseThrow(() -> new LlmSettingsException(
                "UNKNOWN_LLM_PROVIDER",
                400,
                "The selected LLM provider is not supported",
                Map.of("providerId", "Select a supported LLM provider")));
    }

    private LlmProviderAdapter adapter(LlmProviderDefinition provider) {
        LlmProviderAdapter adapter = adapters.get(provider.protocol());
        if (adapter == null) {
            throw new LlmSettingsException(
                    "LLM_PROVIDER_ADAPTER_UNAVAILABLE",
                    503,
                    "The selected LLM provider adapter is unavailable");
        }
        return adapter;
    }

    private static Map<kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol,
            LlmProviderAdapter> indexAdapters(List<LlmProviderAdapter> adapters) {
        Map<kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol,
                LlmProviderAdapter> indexed = new LinkedHashMap<>();
        for (LlmProviderAdapter adapter : adapters) {
            if (indexed.putIfAbsent(adapter.protocol(), adapter) != null) {
                throw new IllegalStateException(
                        "multiple LLM provider adapters support " + adapter.protocol());
            }
        }
        return Map.copyOf(indexed);
    }

    private static LlmSettingsException providerFailure(LlmProviderCallException exception) {
        return new LlmSettingsException(
                "LLM_CONNECTION_FAILED",
                exception.retryable() ? 503 : 422,
                exception.retryable()
                        ? "The LLM provider could not be reached"
                        : "The LLM provider rejected the configuration",
                Map.of(),
                exception);
    }
}
