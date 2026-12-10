package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogView;
import kz.kazdream.archmind.servicecatalog.application.ServiceIndexingStatusView;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/services")
public class ServiceCatalogController {

    private final ServiceCatalogUseCase catalog;

    public ServiceCatalogController(ServiceCatalogUseCase catalog) {
        this.catalog = catalog;
    }

    @PostMapping
    public ResponseEntity<ServiceCatalogView> register(@Valid @RequestBody CreateServiceRequest request) {
        ServiceCatalogView registered = catalog.register(request.toCommand());
        return ResponseEntity.created(URI.create("/api/services/" + registered.id())).body(registered);
    }

    @GetMapping
    public List<ServiceCatalogView> list() {
        return catalog.list();
    }

    @GetMapping("/{serviceId}")
    public ServiceCatalogView get(@PathVariable UUID serviceId) {
        return catalog.get(serviceId);
    }

    @PutMapping("/{serviceId}")
    public ServiceCatalogView update(
            @PathVariable UUID serviceId, @Valid @RequestBody UpdateServiceRequest request) {
        return catalog.update(serviceId, request.toCommand());
    }

    @PatchMapping("/{serviceId}/activation")
    public ServiceCatalogView changeActivation(
            @PathVariable UUID serviceId, @Valid @RequestBody ChangeActivationRequest request) {
        return catalog.changeActivation(serviceId, request.active());
    }

    @DeleteMapping("/{serviceId}")
    public ResponseEntity<Void> remove(@PathVariable UUID serviceId) {
        catalog.remove(serviceId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{serviceId}/status")
    public ServiceIndexingStatusView status(@PathVariable UUID serviceId) {
        return catalog.getIndexingStatus(serviceId);
    }
}
