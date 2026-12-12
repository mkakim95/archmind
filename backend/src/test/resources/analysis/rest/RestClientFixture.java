package fixtures;

import org.springframework.http.HttpMethod;
import org.springframework.web.client.RestClient;

class RestClientFixture {
    final RestClient client = RestClient.builder()
            .baseUrl("https://consumer-service/api")
            .build();

    Resource read() {
        return client.get()
                .uri("/resources")
                .retrieve().body(Resource.class);
    }

    void update(Change change) {
        client.method(HttpMethod.PUT).uri("/resources/{id}", 1)
                .body(change).retrieve().toEntity(Resource.class);
    }

    void unrelated(Other client) {
        client.get().uri("/ignored");
    }
}
