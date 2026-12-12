package kz.kazdream.archmind.diagram.infrastructure.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.diagram.application.port.in.LandscapeDiagramUseCase;
import kz.kazdream.archmind.diagram.domain.DiagramType;
import kz.kazdream.archmind.diagram.application.port.in.VerifiedDiagramUseCase;
import kz.kazdream.archmind.diagram.domain.VerifiedDiagram;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/diagrams")
public class VerifiedDiagramController {

    private final VerifiedDiagramUseCase diagrams;

    private final LandscapeDiagramUseCase landscapes;

    public VerifiedDiagramController(VerifiedDiagramUseCase diagrams, LandscapeDiagramUseCase landscapes) {
        this.landscapes = landscapes;
        this.diagrams = diagrams;
    }

    @PostMapping
    public ResponseEntity<VerifiedDiagram> generate(
            @Valid @RequestBody GenerateDiagramRequest request) {
        return diagrams.generate(request.toCommand())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/landscape")
    public ResponseEntity<VerifiedDiagram> landscape(@Valid @RequestBody LandscapeRequest request) {
        return landscapes.landscape(request.serviceIds(), request.type(), request.focusServiceId(),
                        request.depth() == null ? 1 : request.depth())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    public record LandscapeRequest(
            @Null String environment, @Null String revision,
            @NotEmpty @Size(max = 50) Set<@NotNull UUID> serviceIds,
            @NotNull DiagramType type,
            UUID focusServiceId,
            @Min(1) @Max(2) Integer depth) {

        @AssertTrue
        public boolean isValidScope() {
            return type != DiagramType.AUTO && (focusServiceId == null
                    || (serviceIds != null && serviceIds.contains(focusServiceId)));
        }
    }
}
