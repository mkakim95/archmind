package kz.kazdream.archmind.chat.domain;

import java.util.List;
import java.util.UUID;

/** A validated piece of the answer and the exact sources supporting it. */
public record CitedPassage(String text, List<UUID> evidenceIds) {
    public CitedPassage {
        evidenceIds = List.copyOf(evidenceIds);
    }
}
