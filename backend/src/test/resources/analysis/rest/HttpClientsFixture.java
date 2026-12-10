package fixtures;

import okhttp3.OkHttpClient;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@FeignClient(name = "inventory-service")
@RequestMapping("/api")
interface InventoryClient {

    @GetMapping("/items/{id}")
    Item find(String id);
}

class HttpClientsFixture {

    private final RestTemplate restTemplate;
    private final WebClient webClient = WebClient.builder()
            .baseUrl("http://shipping-service")
            .build();

    HttpClientsFixture(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    Invoice invoice(String id) {
        return restTemplate.exchange(
                "https://billing-service/api/invoices/{id}",
                HttpMethod.GET,
                HttpEntity.EMPTY,
                Invoice.class,
                id).getBody();
    }

    Resource resource(String id) {
        return webClient.get()
                .uri("/api/resources/{id}", id)
                .retrieve()
                .bodyToMono(Resource.class)
                .block();
    }

    Mono<Resource> create(@RequestBody CreateResource request) {
        return webClient.post()
                .uri("/api/resources")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(Resource.class);
    }

    Invoice dynamic(String id) {
        String dynamicUrl = resolveUrl(id);
        return restTemplate.getForObject(dynamicUrl, Invoice.class);
    }
}
