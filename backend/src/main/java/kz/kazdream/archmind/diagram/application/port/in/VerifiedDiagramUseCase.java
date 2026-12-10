package kz.kazdream.archmind.diagram.application.port.in;

import java.util.Optional;
import kz.kazdream.archmind.diagram.application.DiagramCommand;
import kz.kazdream.archmind.diagram.domain.VerifiedDiagram;

public interface VerifiedDiagramUseCase {

    Optional<VerifiedDiagram> generate(DiagramCommand command);
}
