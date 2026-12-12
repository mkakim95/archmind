package kz.kazdream.archmind.retrieval.infrastructure.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.application.port.in.ScopeNeighborLookup;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ScopeNeighborController {
    private final ScopeNeighborLookup lookup;

    public ScopeNeighborController(ScopeNeighborLookup lookup) {
        this.lookup = lookup;
    }

    @PostMapping("/api/chat/scope/neighbors")
    public List<ScopeNeighborLookup.Neighbor> neighbors(@Valid @RequestBody Scope scope) {
        return lookup.find(scope.serviceIds());
    }

    public record Scope(
            @Null String environment, @Null String revision,
            @NotEmpty @Size(max = 50) Set<@NotNull UUID> serviceIds) {}
}
