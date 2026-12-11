package kz.kazdream.archmind.chat.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievedRelation;

public final class GroundedAnswerValidator {

    public ValidationResult validate(
            GroundedModelResponse response,
            List<GroundingItem> context,
            Map<String, RetrievalEvidence> suppliedEvidence) {
        if (response == null || response.claims() == null) {
            return new ValidationResult(List.of(), List.of());
        }

        Map<String, GroundingItem> relations = new HashMap<>();
        Map<String, Set<String>> itemEvidence = new HashMap<>();
        Map<String, List<Set<String>>> requiredGroups = new HashMap<>();
        for (GroundingItem item : context) {
            Set<String> group = Set.copyOf(item.evidenceIds());
            itemEvidence.put(item.id(), group);
            if (item.requiresCompleteEvidence()) {
                for (String id : group) {
                    requiredGroups.computeIfAbsent(id, ignored -> new ArrayList<>()).add(group);
                }
            }
            if (item.relation() != null) {
                relations.put(item.relation().id(), item);
            }
        }

        List<GroundedClaim> accepted = new ArrayList<>();
        Map<String, RetrievalEvidence> cited = new LinkedHashMap<>();
        Set<String> claimIdentities = new LinkedHashSet<>();
        for (GroundedClaim claim : response.claims().stream().limit(100).toList()) {
            if (!validText(claim) || claim.evidenceIds().isEmpty()) {
                continue;
            }
            List<String> citationIds = claim.evidenceIds().stream().distinct().toList();
            if (citationIds.stream().anyMatch(id -> !suppliedEvidence.containsKey(id))) {
                continue;
            }
            if (!requiredGroups.isEmpty() && !hasCompleteGroups(Set.copyOf(citationIds), requiredGroups)) {
                continue;
            }
            if (!validRelationClaim(claim.relation(), citationIds, relations, itemEvidence)) {
                continue;
            }
            String identity = claim.text().strip() + "\u0000" + citationIds;
            if (!claimIdentities.add(identity)) {
                continue;
            }
            GroundedClaim normalized = new GroundedClaim(
                    claim.text().strip(), citationIds, claim.relation(), claim.pathId());
            accepted.add(normalized);
            citationIds.forEach(id -> cited.putIfAbsent(id, suppliedEvidence.get(id)));
        }
        return new ValidationResult(accepted, List.copyOf(cited.values()));
    }

    private static boolean hasCompleteGroups(Set<String> cited, Map<String, List<Set<String>>> requiredGroups) {
        for (String id : cited) {
            var groups = requiredGroups.get(id);
            if (groups != null && groups.stream().noneMatch(cited::containsAll)) return false;
        }
        return true;
    }

    private static boolean validText(GroundedClaim claim) {
        return claim != null && claim.text() != null && !claim.text().isBlank()
                && claim.text().strip().length() <= 4_000;
    }

    private static boolean validRelationClaim(
            GroundedRelationClaim claim,
            List<String> citationIds,
            Map<String, GroundingItem> relations,
            Map<String, Set<String>> itemEvidence) {
        if (claim == null) {
            return true;
        }
        GroundingItem item = relations.get(claim.relationId());
        if (item == null) {
            return false;
        }
        RetrievedRelation stored = item.relation();
        if (!stored.type().equals(claim.type())
                || !stored.source().equals(claim.source())
                || !stored.target().equals(claim.target())) {
            return false;
        }
        return citationIds.stream().anyMatch(itemEvidence.get(item.id())::contains);
    }

    public record ValidationResult(
            List<GroundedClaim> claims,
            List<RetrievalEvidence> evidence) {

        public ValidationResult {
            claims = List.copyOf(claims);
            evidence = List.copyOf(evidence);
        }
    }
}
