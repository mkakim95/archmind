package fixtures;

import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/")
class ControllerFixture {

    @PostMapping(path = {"/orders", "/orders/"}, consumes = "application/json")
    ResponseEntity<List<OrderResponse>> create(@RequestBody CreateOrderRequest request) {
        return null;
    }

    @GetMapping("${orders.lookup-path}")
    OrderResponse find() {
        return null;
    }
}
