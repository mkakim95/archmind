package kz.kazdream.archmind.knowledge.application.port.out;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.ArchitectureRelation;
import kz.kazdream.archmind.knowledge.domain.Evidence;

/**
 * Persistence boundary for canonical architecture facts and their source
 * evidence. No persistence-specific row type crosses this boundary.
 */
public interface ArchitectureKnowledgeRepository {

    ArchitectureNode upsertNode(ArchitectureNode node);

    ArchitectureRelation upsertRelation(ArchitectureRelation relation);

    /**
     * Upserts a node and its evidence in one transaction while preserving the
     * exact attributes supplied by this observation.
     */
    SavedNodeObservation upsertNodeWithEvidence(
            ArchitectureNode observation,
            Evidence evidence);

    Evidence attachRelationEvidence(UUID relationId, Evidence evidence);

    List<Evidence> findActiveEvidenceForRelation(UUID relationId);

    boolean isRelationSupported(UUID relationId);
}
