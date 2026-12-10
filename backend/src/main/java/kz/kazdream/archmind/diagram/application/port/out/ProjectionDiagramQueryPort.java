package kz.kazdream.archmind.diagram.application.port.out;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramRelation;
import kz.kazdream.archmind.linking.domain.ProjectionReadResult;

public interface ProjectionDiagramQueryPort {

    /**
     * Reads confirmed interactions for exactly the selected service scope. An
     * empty interactionTypes set means all registered/future interaction types.
     */
    ProjectionReadResult<List<StoredDiagramRelation>> findVerifiedInteractions(
            Set<UUID> selectedServiceIds,
            Set<String> interactionTypes,
            double minimumEvidenceConfidence);
}
