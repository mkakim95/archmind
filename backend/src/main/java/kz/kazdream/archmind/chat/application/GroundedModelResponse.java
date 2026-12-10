package kz.kazdream.archmind.chat.application;

import java.util.List;

public record GroundedModelResponse(List<GroundedClaim> claims) {

    public GroundedModelResponse {
        claims = claims == null ? List.of() : List.copyOf(claims);
    }
}
