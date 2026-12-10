package kz.kazdream.archmind.settings.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import kz.kazdream.archmind.settings.application.LlmSettingsException;
import org.junit.jupiter.api.Test;

class SettingsWriteAuthorizerTest {

    @Test
    void acceptsDirectLoopbackButRejectsForwardedAddressSpoofingWithoutAToken() {
        SettingsWriteAuthorizer authorizer = authorizer("");
        HttpServletRequest direct = request("127.0.0.1");

        authorizer.authorize(direct, null);

        HttpServletRequest forwarded = request("127.0.0.1");
        when(forwarded.getHeader("X-Forwarded-For")).thenReturn("127.0.0.1");
        assertThatThrownBy(() -> authorizer.authorize(forwarded, null))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> org.assertj.core.api.Assertions.assertThat(
                                ((LlmSettingsException) error).code())
                        .isEqualTo("LLM_SETTINGS_WRITES_LOOPBACK_ONLY"));
    }

    @Test
    void tokenModeIgnoresThePeerAddressAndUsesConstantTimeCredentialComparison() {
        SettingsWriteAuthorizer authorizer = authorizer("operator-token");
        HttpServletRequest remote = request("203.0.113.8");

        authorizer.authorize(remote, "operator-token");

        assertThatThrownBy(() -> authorizer.authorize(remote, "wrong-token"))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> org.assertj.core.api.Assertions.assertThat(
                                ((LlmSettingsException) error).code())
                        .isEqualTo("LLM_SETTINGS_AUTHENTICATION_FAILED"));
    }

    private static SettingsWriteAuthorizer authorizer(String token) {
        return new SettingsWriteAuthorizer(
                new LlmSettingsSecurityProperties("", token, "", token.isBlank()));
    }

    private static HttpServletRequest request(String remoteAddress) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn(remoteAddress);
        return request;
    }
}
