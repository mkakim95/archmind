package fixtures;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.annotation.*;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import org.springframework.http.ResponseEntity;

@HttpExchange(url = "/api")
interface ResourceApi {
    @GetExchange("/resources")
    Resource read();

    @HttpExchange(method = "POST", url = "/resources")
    ResponseEntity<Resource> create(@RequestBody Change change);
}

interface LocalApi {
    @GetExchange("/local") String read();
}

@RestController
class LocalController implements LocalApi {
    public String read() { return ""; }
}

class Clients {
    ResourceApi client() {
        RestClient rest = RestClient.create("https://consumer-service");
        RestClientAdapter adapter = RestClientAdapter.create(rest);
        HttpServiceProxyFactory factory = HttpServiceProxyFactory.builderFor(adapter).build();
        return factory.createClient(ResourceApi.class);
    }
}
