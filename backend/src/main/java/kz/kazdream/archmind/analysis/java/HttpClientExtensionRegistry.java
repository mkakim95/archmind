package kz.kazdream.archmind.analysis.java;

import java.util.List;
import java.util.Optional;

/**
 * Explicit registry for HTTP libraries recognized by the Java REST analyzer.
 *
 * <p>Adding a client requires a dedicated AST extractor and fixture tests.
 * Imports listed as unsupported are emitted as unsupported observations; they
 * are never interpreted through broad method-name or URL regular expressions.
 */
public final class HttpClientExtensionRegistry {

    private static final List<ClientExtension> EXTENSIONS = List.of(
            new ClientExtension("spring-openfeign", "org.springframework.cloud.openfeign.", true),
            new ClientExtension("spring-webclient", "org.springframework.web.reactive.function.client.", true),
            new ClientExtension("spring-resttemplate", "org.springframework.web.client.RestTemplate", true),
            new ClientExtension("spring-restclient", "org.springframework.web.client.RestClient", false),
            new ClientExtension("spring-http-interface", "org.springframework.web.service.annotation.", false),
            new ClientExtension("jdk-http-client", "java.net.http.HttpClient", false),
            new ClientExtension("okhttp", "okhttp3.", false),
            new ClientExtension("apache-httpclient", "org.apache.hc.client", false),
            new ClientExtension("retrofit", "retrofit2.", false));

    public Optional<ClientExtension> find(String importedType) {
        return EXTENSIONS.stream()
                .filter(extension -> importedType.startsWith(extension.importPrefix()))
                .findFirst();
    }

    public List<ClientExtension> extensions() {
        return EXTENSIONS;
    }

    public record ClientExtension(String id, String importPrefix, boolean supported) {}
}
