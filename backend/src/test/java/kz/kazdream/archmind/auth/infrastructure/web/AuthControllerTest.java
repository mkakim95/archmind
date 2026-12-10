package kz.kazdream.archmind.auth.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

class AuthControllerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);

    private AuthenticationService authentication;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = mvcFor(properties(true));
    }

    @Test
    void handsOutAnHttpOnlySameSiteCookieAndNeverTheTokenItself() throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"operator\",\"password\":\"correct-horse\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.username").value("operator"))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn();

        String cookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(cookie)
                .startsWith(SessionCookies.NAME + "=")
                .contains("HttpOnly")
                .contains("SameSite=Strict");
        assertThat(result.getResponse().getContentAsString())
                .as("the session token travels only in the cookie")
                .doesNotContain(tokenOf(cookie));
    }

    @Test
    void answersWrongCredentialsWithTheSharedErrorBodyAndNoCookie() throws Exception {
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"operator\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_INVALID_CREDENTIALS"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void doesNotSayWhichHalfOfTheCredentialWasWrong() throws Exception {
        String unknownUser = body(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"intruder\",\"password\":\"correct-horse\"}"));
        String wrongPassword = body(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"operator\",\"password\":\"wrong\"}"));

        // The bodies differ only in their timestamp, which carries nothing about the guess.
        assertThat(withoutTimestamp(unknownUser)).isEqualTo(withoutTimestamp(wrongPassword));
    }

    @Test
    void rejectsAnEmptyCredentialBeforeItReachesTheComparison() throws Exception {
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void reportsHowLongAThrottledClientMustWait() throws Exception {
        mvc = mvcFor(new AuthProperties(
                true, "operator", "correct-horse", Duration.ofHours(12), 2, Duration.ofMinutes(1)));
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"operator\",\"password\":\"guess\"}"))
                    .andExpect(status().isUnauthorized());
        }

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"operator\",\"password\":\"correct-horse\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AUTH_TOO_MANY_ATTEMPTS"))
                .andExpect(header().string("Retry-After", "30"));
    }

    @Test
    void endsTheSessionAndExpiresTheCookieOnSignOut() throws Exception {
        AuthSession session = authentication.login("operator", "correct-horse", "203.0.113.10");

        mvc.perform(post("/api/auth/logout").cookie(new Cookie(SessionCookies.NAME, session.token())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(false))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));

        assertThat(authentication.resolve(session.token()))
                .as("the token is refused even if the browser keeps replaying it")
                .isEmpty();
    }

    @Test
    void signsOutCleanlyEvenWhenTheServerAlreadyForgotTheSession() throws Exception {
        mvc.perform(post("/api/auth/logout"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(false));
    }

    @Test
    void reportsTheSessionTheFilterResolvedForThisRequest() throws Exception {
        AuthSession session = authentication.login("operator", "correct-horse", "203.0.113.10");

        mvc.perform(get("/api/auth/session")
                        .requestAttr(AuthenticationFilter.SESSION_ATTRIBUTE, session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.username").value("operator"));
    }

    @Test
    void reportsNoSessionWhenTheRequestCarriesNone() throws Exception {
        mvc.perform(get("/api/auth/session"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(false))
                .andExpect(jsonPath("$.username").doesNotExist());
    }

    @Test
    void tellsTheInterfaceToProceedWhenTheDeploymentTurnedAuthenticationOff() throws Exception {
        mvcFor(properties(false))
                .perform(get("/api/auth/session"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true));
    }

    private MockMvc mvcFor(AuthProperties properties) {
        authentication = new AuthenticationService(
                properties, new InMemorySessionStore(CLOCK), new InMemoryRateLimiter(CLOCK), CLOCK);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return MockMvcBuilders.standaloneSetup(new AuthController(authentication, properties))
                .setControllerAdvice(new AuthExceptionHandler())
                .setValidator(validator)
                .build();
    }

    private String body(org.springframework.test.web.servlet.RequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getContentAsString();
    }

    private static AuthProperties properties(boolean enabled) {
        return new AuthProperties(
                enabled, "operator", "correct-horse", Duration.ofHours(12), 10, Duration.ofMinutes(5));
    }

    private static String withoutTimestamp(String body) {
        return body.replaceAll("\"timestamp\":\"[^\"]*\",?", "");
    }

    private static String tokenOf(String setCookieHeader) {
        int start = setCookieHeader.indexOf('=') + 1;
        int end = setCookieHeader.indexOf(';', start);
        return setCookieHeader.substring(start, end < 0 ? setCookieHeader.length() : end);
    }
}
