package kz.kazdream.archmind.settings.infrastructure.security;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import kz.kazdream.archmind.settings.application.LlmSettingsException;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import org.springframework.stereotype.Component;

@Component
public final class ProviderEndpointPolicy {

    private final Set<String> allowedOrigins;

    public ProviderEndpointPolicy(LlmSettingsSecurityProperties properties) {
        this.allowedOrigins = parseOrigins(properties.allowedProviderOrigins());
    }

    public URI validate(LlmProviderDefinition provider, String rawBaseUrl) {
        URI uri;
        try {
            uri = URI.create(rawBaseUrl);
        } catch (IllegalArgumentException exception) {
            throw invalid("Enter a valid provider base URL");
        }
        String scheme = lower(uri.getScheme());
        if (!scheme.equals("https") && !scheme.equals("http")) {
            throw invalid("The provider base URL must use http or https");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw invalid("The provider base URL must not contain credentials, a query, or a fragment");
        }
        if (blockedMetadataHost(uri.getHost())) {
            throw invalid("Cloud metadata endpoints cannot be used as an LLM provider");
        }

        String defaultBaseUrl = provider.capability().fields().stream()
                .filter(field -> field.key().equals("baseUrl"))
                .map(field -> field.defaultValue() == null ? "" : field.defaultValue().toString())
                .findFirst()
                .orElse("");
        boolean builtInDefault = !defaultBaseUrl.isBlank()
                && normalizeUrl(rawBaseUrl).equals(normalizeUrl(defaultBaseUrl));
        boolean azureResource = provider.id().equals("azure-openai")
                && scheme.equals("https")
                && (lower(uri.getHost()).endsWith(".openai.azure.com")
                        || lower(uri.getHost()).endsWith(".services.ai.azure.com"));
        boolean loopback = loopback(uri.getHost());
        boolean explicitlyAllowed = allowedOrigins.contains(origin(uri));
        if (!builtInDefault && !azureResource && !loopback && !explicitlyAllowed) {
            throw invalid(
                    "This custom provider origin is not allowed; add it to "
                            + "ARCHMIND_SETTINGS_ALLOWED_PROVIDER_ORIGINS");
        }
        boolean localServerProvider = provider.id().equals("ollama")
                || provider.id().equals("lm-studio")
                || provider.id().equals("vllm");
        if (scheme.equals("http")
                && !loopback
                && !(localServerProvider && explicitlyAllowed)) {
            throw invalid(
                    "HTTP is allowed only for loopback or an explicitly approved "
                            + "Ollama, LM Studio, or vLLM origin");
        }
        return uri;
    }

    public boolean isLiteralLoopback(String rawBaseUrl) {
        try {
            URI uri = URI.create(rawBaseUrl);
            return uri.getHost() != null && loopback(uri.getHost());
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static Set<String> parseOrigins(String configured) {
        if (configured == null || configured.isBlank()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        Arrays.stream(configured.split(","))
                .map(String::strip)
                .filter(value -> !value.isBlank())
                .map(URI::create)
                .map(ProviderEndpointPolicy::origin)
                .forEach(result::add);
        return Set.copyOf(result);
    }

    private static String origin(URI uri) {
        int port = uri.getPort();
        String defaultPort = (port < 0
                || (port == 443 && "https".equalsIgnoreCase(uri.getScheme()))
                || (port == 80 && "http".equalsIgnoreCase(uri.getScheme())))
                ? ""
                : ":" + port;
        return lower(uri.getScheme()) + "://" + lower(uri.getHost()) + defaultPort;
    }

    private static boolean loopback(String host) {
        if ("localhost".equalsIgnoreCase(host)) {
            return true;
        }
        String literal = host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1)
                : host;
        boolean ipLiteral = literal.indexOf(':') >= 0
                || literal.matches("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}");
        if (!ipLiteral) {
            return false;
        }
        try {
            return InetAddress.getByName(literal).isLoopbackAddress();
        } catch (UnknownHostException exception) {
            return false;
        }
    }

    private static boolean blockedMetadataHost(String host) {
        String normalized = lower(host);
        return normalized.equals("169.254.169.254")
                || normalized.equals("metadata.google.internal")
                || normalized.equals("metadata.azure.internal");
    }

    private static String normalizeUrl(String value) {
        if (value == null) {
            return "";
        }
        return value.strip().replaceAll("/+$", "").toLowerCase(Locale.ROOT);
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static LlmSettingsException invalid(String message) {
        return new LlmSettingsException(
                "LLM_SETTINGS_VALIDATION_FAILED",
                400,
                "The LLM configuration is invalid",
                java.util.Map.of("baseUrl", message));
    }
}
