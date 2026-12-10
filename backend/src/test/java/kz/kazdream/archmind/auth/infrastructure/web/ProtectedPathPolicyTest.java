package kz.kazdream.archmind.auth.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProtectedPathPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/services",
        "/api/services/8b1f",
        "/api/services/8b1f/reindex",
        "/api/chat/messages",
        "/api/diagrams",
        "/api/settings/llm",
        "/api/auth/session",
        "/actuator",
        "/actuator/prometheus",
        "/actuator/metrics",
        "/actuator/info",
    })
    void requiresASessionForEveryInterfaceAndOperationsEndpoint(String path) {
        assertThat(ProtectedPathPolicy.requiresSession(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/auth/login", "/api/auth/logout"})
    void leavesSigningInAndOutReachable(String path) {
        assertThat(ProtectedPathPolicy.requiresSession(path)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void leavesTheContainerProbesReachable(String path) {
        assertThat(ProtectedPathPolicy.requiresSession(path)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/gitlab/webhooks/push",
        "/api/github/webhooks/push",
        "/api/gitea/webhooks/push",
        "/api/some-future-provider/webhooks/push",
    })
    void exemptsProviderWebhooksByShapeRatherThanByProviderName(String path) {
        assertThat(ProtectedPathPolicy.requiresSession(path)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/index.html", "/assets/index-a1b2c3.js", "/favicon.ico"})
    void servesTheInterfaceShellSoTheSignInPageCanLoad(String path) {
        assertThat(ProtectedPathPolicy.requiresSession(path)).isFalse();
    }

    @Test
    void protectsAnEndpointNobodyRememberedToList() {
        assertThat(ProtectedPathPolicy.requiresSession("/api/some/endpoint/added/later")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/gitlab/webhooks/../../services",
        "/api//auth/login",
        "/api/auth/login/../../services",
        "/api\\services",
    })
    void refusesToReadAnExemptionOutOfAPathTheContainerDidNotNormalize(String path) {
        assertThat(ProtectedPathPolicy.requiresSession(path)).isTrue();
    }

    @Test
    void treatsAWebhookLikeSegmentOutsideItsPositionAsProtected() {
        assertThat(ProtectedPathPolicy.requiresSession("/api/webhooks")).isTrue();
        assertThat(ProtectedPathPolicy.requiresSession("/api/services/webhooks")).isTrue();
        assertThat(ProtectedPathPolicy.requiresSession("/api/gitlab/webhooks")).isTrue();
    }
}
