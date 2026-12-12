package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.DiscoveryService;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/discovery")
public class DiscoveryController {
    public record Create(SourceProvider provider, String namespace, UUID targetGroupId, Integer intervalHours,
            Boolean enabled) {}
    public record Update(Boolean enabled) {}
    public record Id(UUID id) {}

    private final DiscoveryService discovery;

    public DiscoveryController(DiscoveryService discovery) {
        this.discovery = discovery;
    }

    @PostMapping("/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    public Id subscribe(@RequestBody Create request) {
        return new Id(discovery.subscribe(request.provider(), request.namespace(), request.targetGroupId(),
                request.intervalHours() == null ? 6 : request.intervalHours(),
                request.enabled() == null || request.enabled()));
    }

    @PatchMapping("/subscriptions/{id}")
    public Id enable(@PathVariable UUID id, @RequestBody Update request) {
        discovery.enable(id, request.enabled());
        return new Id(id);
    }

    @PostMapping("/subscriptions/{id}/scans")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Id scan(@PathVariable UUID id) {
        return new Id(discovery.scan(id));
    }

    @GetMapping("/subscriptions")
    public List<DiscoveryService.Subscription> subscriptions() {
        return discovery.subscriptions();
    }

    @GetMapping("/scans/{id}")
    public DiscoveryService.Preview preview(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "50") int limit) {
        return discovery.preview(id, offset, limit);
    }
}
