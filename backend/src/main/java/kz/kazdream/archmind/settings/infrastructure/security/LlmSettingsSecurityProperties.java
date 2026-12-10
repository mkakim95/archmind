package kz.kazdream.archmind.settings.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "archmind.settings")
public record LlmSettingsSecurityProperties(
        String encryptionKey,
        String adminToken,
        String allowedProviderOrigins,
        boolean allowLoopbackWrites) {

    public LlmSettingsSecurityProperties {
        encryptionKey = clean(encryptionKey);
        adminToken = clean(adminToken);
        allowedProviderOrigins = clean(allowedProviderOrigins);
    }

    public String writeProtection() {
        if (!adminToken.isBlank()) {
            return "TOKEN_REQUIRED";
        }
        return allowLoopbackWrites ? "LOOPBACK_ONLY" : "WRITE_DISABLED";
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }

    @Override
    public String toString() {
        return "LlmSettingsSecurityProperties[encryptionKey=<redacted>, adminToken=<redacted>, "
                + "allowedProviderOrigins=" + allowedProviderOrigins
                + ", allowLoopbackWrites=" + allowLoopbackWrites + "]";
    }
}
