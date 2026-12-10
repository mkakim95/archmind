package kz.kazdream.archmind.chat.application;

public record GroundedRelationClaim(
        String relationId,
        String type,
        String source,
        String target) {}
