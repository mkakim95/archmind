package kz.kazdream.archmind.chat.application;

import java.util.List;

public record GroundedClaim(
        String text,
        List<String> evidenceIds,
        GroundedRelationClaim relation,
        String pathId) {

    public GroundedClaim(
            String text,
            List<String> evidenceIds,
            GroundedRelationClaim relation) {
        this(text, evidenceIds, relation, null);
    }

    public GroundedClaim {
        evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
    }
}
