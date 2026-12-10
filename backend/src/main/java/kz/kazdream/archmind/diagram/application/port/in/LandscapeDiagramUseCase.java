package kz.kazdream.archmind.diagram.application.port.in;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.diagram.domain.DiagramType;
import kz.kazdream.archmind.diagram.domain.VerifiedDiagram;

public interface LandscapeDiagramUseCase {
    Optional<VerifiedDiagram> landscape(Set<UUID> serviceIds, DiagramType layer, UUID focusServiceId, int depth);
}
