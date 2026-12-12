package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.DiscoveryImportService;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcImportStore;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/discovery")
public class DiscoveryImportController {
    private final DiscoveryImportService imports;

    public DiscoveryImportController(DiscoveryImportService imports) {
        this.imports = imports;
    }

    record Selection(Map<Long, String> selectedNames, String idempotencyKey) {}
    record Accepted(UUID id) {}

    @PostMapping("/scans/{id}/imports")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted submit(@PathVariable UUID id, @RequestBody Selection selection) {
        return new Accepted(imports.submit(id, selection.selectedNames(), selection.idempotencyKey()));
    }

    @GetMapping("/imports")
    List<JdbcImportStore.Summary> recent() {
        return imports.recent();
    }

    @GetMapping("/imports/{id}")
    JdbcImportStore.Receipt get(@PathVariable UUID id) {
        return imports.get(id);
    }

    @PostMapping("/imports/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted retry(@PathVariable UUID id) {
        imports.retry(id);
        return new Accepted(id);
    }
}
