package kz.kazdream.archmind.retrieval.application.port.out;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.ProjectionReadResult;
import kz.kazdream.archmind.retrieval.application.StructuredFactIntent;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;

public interface ProjectionFactQueryPort {

    ProjectionReadResult<List<RetrievalCandidate>> findHttpFacts(
            StructuredFactIntent intent, Set<UUID> selectedServiceIds, int limit);
}
