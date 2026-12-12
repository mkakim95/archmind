package kz.kazdream.archmind.auth.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import kz.kazdream.archmind.auth.AuthProperties;
import kz.kazdream.archmind.auth.application.AuthenticationService;
import kz.kazdream.archmind.auth.domain.AuthSession;
import kz.kazdream.archmind.auth.infrastructure.persistence.InMemorySessionStore;
import kz.kazdream.archmind.infrastructure.ratelimit.InMemoryRateLimiter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class AuthenticationFilterTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);

    private static final String CONTEXT_PATH = "/archmind";

    /**
     * The endpoints an unauthenticated caller could reach before this filter
     * existed. Each one either destroys catalog state, spends chat-model budget,
     * starts indexing work, or exposes operational metrics.
     */
    @ParameterizedTest
    @CsvSource({
        "DELETE, /api/services/8b1f",
        "POST,   /api/chat/messages",
        "POST,   /api/services/8b1f/reindex",
        "POST,   /api/services/8b1f/embeddings/retry",
        "GET,    /api/services",
        "GET,    /actuator/prometheus",
        "GET,    /actuator/metrics",
    })
    void refusesTheRequestBeforeItReachesTheApplication(String method, String path) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter().doFilter(request(method, path), response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(chain.getRequest()).as("the request never reaches the controller").isNull();
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString())
                .contains("\"code\":\"AUTH_REQUIRED\"")
                .contains("\"status\":401");
    }

    @ParameterizedTest
    @CsvSource({
        "POST, /api/auth/login",
        "POST, /api/auth/logout",
        "POST, /api/gitlab/webhooks/push",
        "POST, /api/github/webhooks/push",
        "POST, /api/gitea/webhooks/push",
        "GET,  /actuator/health",
        "GET,  /actuator/health/readiness",
        "GET,  /index.html",
        "GET,  /assets/index-a1b2c3.js",
    })
    void letsSignInWebhooksProbesAndTheInterfaceShellThrough(String method, String path) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter().doFilter(request(method, path), response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void admitsARequestCarryingALiveSessionAndPublishesItDownstream() throws Exception {
        AuthenticationService authentication = authentication(properties(true));
        AuthSession session = authentication.login("operator", "correct-horse", "203.0.113.10");
        MockHttpServletRequest request = request("DELETE", "/api/services/8b1f");
        request.setCookies(new Cookie(SessionCookies.NAME, session.token()));
        MockFilterChain chain = new MockFilterChain();

        new AuthenticationFilter(authentication, properties(true), mapper())
                .doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(request.getAttribute(AuthenticationFilter.SESSION_ATTRIBUTE))
                .isInstanceOfSatisfying(AuthSession.class, live ->
                        assertThat(live.username()).isEqualTo("operator"));
    }

    @Test
    void clearsAStaleCookieSoTheBrowserStopsReplayingADeadToken() throws Exception {
        MockHttpServletRequest request = request("GET", "/api/services");
        request.setCookies(new Cookie(SessionCookies.NAME, "expired-or-forged"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter().doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("Set-Cookie"))
                .contains(SessionCookies.NAME + "=")
                .contains("Max-Age=0")
                .contains("HttpOnly")
                .contains("SameSite=Strict")
                .contains("Path=" + CONTEXT_PATH);
    }

    @Test
    void leavesEveryEndpointOpenOnlyWhenTheDeploymentTurnsAuthenticationOff() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        AuthProperties disabled = properties(false);

        new AuthenticationFilter(authentication(disabled), disabled, mapper())
                .doFilter(request("DELETE", "/api/services/8b1f"), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNotNull();
    }

    private static AuthenticationFilter filter() {
        return new AuthenticationFilter(authentication(properties(true)), properties(true), mapper());
    }

    private static AuthenticationService authentication(AuthProperties properties) {
        return new AuthenticationService(
                properties, new InMemorySessionStore(CLOCK), new InMemoryRateLimiter(CLOCK), CLOCK);
    }

    private static AuthProperties properties(boolean enabled) {
        return new AuthProperties(
                enabled, "operator", "correct-horse", Duration.ofHours(12), 10, Duration.ofMinutes(5));
    }

    private static ObjectMapper mapper() {
        return JsonMapper.builder().build();
    }

    /** A request as the container presents it: the URI still carries the context path. */
    private static MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method.strip(), CONTEXT_PATH + path.strip());
        request.setContextPath(CONTEXT_PATH);
        request.setRemoteAddr("203.0.113.10");
        return request;
    }
}
