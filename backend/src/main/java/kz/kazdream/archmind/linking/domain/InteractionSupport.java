package kz.kazdream.archmind.linking.domain;

import java.util.UUID;

public record InteractionSupport(Kind kind, UUID id, String role) {

    public InteractionSupport {
        if (kind == null || id == null || role == null || role.isBlank()) {
            throw new IllegalArgumentException("interaction support is invalid");
        }
        role = role.strip();
    }

    public enum Kind {
        NODE,
        RELATION,
        EVIDENCE
    }
}
