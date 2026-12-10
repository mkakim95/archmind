package kz.kazdream.archmind.linking.application.port.out;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;

public interface ArchitectureProjectionStore {

    boolean replace(
            UUID serviceId,
            UUID indexedCommitId,
            long generation,
            int analysisContractVersion,
            String resolverSetVersion,
            List<ResolvedInteraction> interactions);
}
