package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.retrieval.PathRetrievalProperties;
import kz.kazdream.archmind.retrieval.application.port.out.ArchitecturePathQueryPort;
import kz.kazdream.archmind.retrieval.domain.ArchitecturePathStep;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalResponse;
import kz.kazdream.archmind.retrieval.domain.RetrievedPath;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class JdbcArchitecturePathQueryAdapter implements ArchitecturePathQueryPort {

    private final JdbcPathCandidateQuery candidates;
    private final JdbcPathStepLoader steps;
    private final ProjectionReadinessQueryPort readiness;
    private final PathRetrievalProperties properties;
    private final ArchitecturePathAssembler assembler = new ArchitecturePathAssembler();

    public JdbcArchitecturePathQueryAdapter(
            JdbcPathCandidateQuery candidates,
            JdbcPathStepLoader steps,
            ProjectionReadinessQueryPort readiness,
            PathRetrievalProperties properties) {
        this.candidates = candidates;
        this.steps = steps;
        this.readiness = readiness;
        this.properties = properties;
    }

    @Override
    public PathRetrievalResponse findPaths(PathRetrievalRequest request) {
        ProjectionAvailability projection = readiness.aggregate(request.serviceIds());
        if (request.serviceIds().size() < 2) {
            return new PathRetrievalResponse(
                    projection, PathAvailability.SELECTION_TOO_NARROW, List.of());
        }
        if (!properties.enabled()) {
            return new PathRetrievalResponse(
                    projection, PathAvailability.NOT_BUILT, List.of());
        }
        if (projection != ProjectionAvailability.READY) {
            return new PathRetrievalResponse(
                    projection, PathAvailability.fromProjection(projection), List.of());
        }
        List<PathCandidate> pathCandidates = candidates.find(request);
        if (pathCandidates.isEmpty()) {
            return new PathRetrievalResponse(
                    projection, PathAvailability.NO_CONFIRMED_PATH, List.of());
        }
        Set<UUID> interactionIds = new LinkedHashSet<>();
        pathCandidates.forEach(candidate -> interactionIds.addAll(candidate.interactionIds()));
        Map<UUID, ArchitecturePathStep> loadedSteps =
                steps.load(interactionIds, request.serviceIds());
        List<RetrievedPath> paths =
                assembler.assemble(pathCandidates, loadedSteps, properties.limit());
        return paths.isEmpty()
                ? new PathRetrievalResponse(
                        projection, PathAvailability.NO_CONFIRMED_PATH, List.of())
                : new PathRetrievalResponse(projection, PathAvailability.READY, paths);
    }
}
