package kz.kazdream.archmind.diagram.infrastructure.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.diagram.application.DiagramCommand;
import kz.kazdream.archmind.diagram.domain.DiagramType;

public record GenerateDiagramRequest(
        @Null String environment, @Null String revision,
        @NotBlank @Size(max = 8_000) String question,
        @NotEmpty @Size(max = 50) List<@NotNull UUID> serviceIds,
        DiagramType type,
        @Size(max = 1_000) List<@NotBlank String> selectedNodeIds,
        @Size(max = 1_000) List<@NotBlank String> selectedEdgeIds) {

    DiagramCommand toCommand() {
        return new DiagramCommand(
                question,
                new LinkedHashSet<>(serviceIds),
                type,
                selectedNodeIds == null ? java.util.Set.of() : new LinkedHashSet<>(selectedNodeIds),
                selectedEdgeIds == null ? java.util.Set.of() : new LinkedHashSet<>(selectedEdgeIds));
    }
}
