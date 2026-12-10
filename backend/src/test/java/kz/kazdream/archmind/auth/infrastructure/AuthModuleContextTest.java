package kz.kazdream.archmind.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.auth.AuthProperties;
import kz.kazdream.archmind.auth.application.AuthenticationService;
import kz.kazdream.archmind.auth.application.port.out.SessionStore;
import kz.kazdream.archmind.auth.infrastructure.web.AuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/**
 * Boots the packaged application with its real servlet stack. The unit tests
 * prove the filter's logic; this proves the filter is actually installed in
 * front of the endpoints, which is the part no unit test can see.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.flyway.enabled=false",
            "archmind.indexing.poll-interval=24h",
            "archmind.linking.poll-interval=24h",
            "archmind.ai.embedding.poll-interval=24h",
            "archmind.auth.username=operator",
            "archmind.auth.password=correct-horse"
        })
class AuthModuleContextTest {

    @LocalServerPort
    int port;

    @Autowired
    AuthenticationService authentication;

    @Autowired
    SessionStore sessions;

    @Autowired
    AuthProperties properties;

    @Autowired
    AuthenticationFilter filter;

    @Test
    void wiresTheModuleBehindOneFilter() {
        assertThat(authentication).isNotNull();
        assertThat(sessions).isNotNull();
        assertThat(filter).isNotNull();
        assertThat(properties.username()).isEqualTo("operator");
        assertThat(properties.usesDefaultCredentials()).isFalse();
    }

    /** The endpoints this change was made to close. */
    @Test
    void refusesEveryProtectedEndpointWithoutASession() {
        List<Map.Entry<HttpMethod, String>> endpoints = List.of(
                Map.entry(HttpMethod.DELETE, "/api/services/8b1f"),
                Map.entry(HttpMethod.POST, "/api/chat/messages"),
                Map.entry(HttpMethod.POST, "/api/services/8b1f/reindex"),
                Map.entry(HttpMethod.GET, "/api/services"),
                Map.entry(HttpMethod.GET, "/actuator/prometheus"),
                Map.entry(HttpMethod.GET, "/actuator/metrics"));

        for (Map.Entry<HttpMethod, String> endpoint : endpoints) {
            ResponseEntity<String> response = call(endpoint.getKey(), endpoint.getValue(), null);
            assertThat(response.getStatusCode())
                    .as("%s %s", endpoint.getKey(), endpoint.getValue())
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(response.getBody()).contains("AUTH_REQUIRED");
        }
    }

    @Test
    void keepsTheContainerProbeReachableSoDeploymentsStillStart() {
        assertThat(call(HttpMethod.GET, "/actuator/health", null).getStatusCode())
                .isNotEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void admitsTheSameEndpointOnceTheOperatorHasSignedIn() {
        ResponseEntity<String> login = call(
                HttpMethod.POST,
                "/api/auth/login",
                "{\"username\":\"operator\",\"password\":\"correct-horse\"}");

        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        String cookie = login.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(cookie).contains("HttpOnly").contains("SameSite=Strict");

        ResponseEntity<String> session = client()
                .get()
                .uri("/api/auth/session")
                .header(HttpHeaders.COOKIE, cookie)
                .retrieve()
                .toEntity(String.class);

        assertThat(session.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(session.getBody()).contains("\"authenticated\":true").contains("operator");
    }

    @Test
    void refusesTheCredentialsTheImageShipsWithOnceTheDeploymentSetsItsOwn() {
        ResponseEntity<String> response = call(
                HttpMethod.POST, "/api/auth/login", "{\"username\":\"admin\",\"password\":\"123\"}");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).contains("AUTH_INVALID_CREDENTIALS");
    }

    private ResponseEntity<String> call(HttpMethod method, String path, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return client()
                .method(method)
                .uri(path)
                .headers(target -> target.addAll(headers))
                .body(body == null ? "" : body)
                .exchange((request, response) -> ResponseEntity.status(response.getStatusCode())
                        .headers(response.getHeaders())
                        .body(new String(response.getBody().readAllBytes())), false);
    }

    private RestClient client() {
        return RestClient.builder()
                .baseUrl("http://localhost:" + port + "/archmind")
                .defaultStatusHandler(status -> false, (request, response) -> {})
                .build();
    }
}
