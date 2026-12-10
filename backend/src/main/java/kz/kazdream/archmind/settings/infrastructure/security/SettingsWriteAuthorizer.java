package kz.kazdream.archmind.settings.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import kz.kazdream.archmind.settings.application.LlmSettingsException;
import org.springframework.stereotype.Component;

@Component
public final class SettingsWriteAuthorizer {

    private final LlmSettingsSecurityProperties properties;

    public SettingsWriteAuthorizer(LlmSettingsSecurityProperties properties) {
        this.properties = properties;
    }

    public void authorize(HttpServletRequest request, String suppliedToken) {
        if (!properties.adminToken().isBlank()) {
            byte[] expected = properties.adminToken().getBytes(StandardCharsets.UTF_8);
            byte[] supplied = (suppliedToken == null ? "" : suppliedToken)
                    .getBytes(StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(expected, supplied)) {
                throw new LlmSettingsException(
                        "LLM_SETTINGS_AUTHENTICATION_FAILED",
                        401,
                        "A valid Settings administrator token is required");
            }
            return;
        }
        if (!properties.allowLoopbackWrites()) {
            throw new LlmSettingsException(
                    "LLM_SETTINGS_WRITES_DISABLED",
                    503,
                    "Configure ARCHMIND_SETTINGS_ADMIN_TOKEN, or explicitly enable loopback writes "
                            + "for a local development instance");
        }
        if (hasForwardingHeaders(request) || !loopback(request.getRemoteAddr())) {
            throw new LlmSettingsException(
                    "LLM_SETTINGS_WRITES_LOOPBACK_ONLY",
                    403,
                    "Settings writes are limited to loopback until an administrator token is configured");
        }
    }

    private static boolean hasForwardingHeaders(HttpServletRequest request) {
        return request.getHeader("Forwarded") != null
                || request.getHeader("X-Forwarded-For") != null
                || request.getHeader("X-Real-IP") != null;
    }

    private static boolean loopback(String remoteAddress) {
        try {
            return remoteAddress != null && InetAddress.getByName(remoteAddress).isLoopbackAddress();
        } catch (UnknownHostException exception) {
            return false;
        }
    }
}
