package kz.kazdream.archmind.diagram.infrastructure.web;

import jakarta.validation.Valid;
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

    public VerifiedDiagramController(VerifiedDiagramUseCase diagrams) {
        this.diagrams = diagrams;
    }

    @PostMapping
    public ResponseEntity<VerifiedDiagram> generate(
            @Valid @RequestBody GenerateDiagramRequest request) {
        return diagrams.generate(request.toCommand())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
