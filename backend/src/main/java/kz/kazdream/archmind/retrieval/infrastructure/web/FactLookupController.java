package kz.kazdream.archmind.retrieval.infrastructure.web;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.application.port.in.FactLookup;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/facts")
public class FactLookupController {
    private final FactLookup lookup;

    public FactLookupController(FactLookup lookup) {
        this.lookup = lookup;
    }

    @GetMapping
    public FactLookup.Page search(@RequestParam @Size(max = 256) String q,
                                  @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return lookup.search(q.strip(), offset);
    }

    @GetMapping("/{id}")
    public ResponseEntity<FactLookup.Fact> find(@PathVariable UUID id) {
        return ResponseEntity.of(lookup.find(id));
    }
}
