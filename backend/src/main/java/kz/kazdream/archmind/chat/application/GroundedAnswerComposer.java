package kz.kazdream.archmind.chat.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import kz.kazdream.archmind.chat.application.GroundedAnswerValidator.ValidationResult;
import kz.kazdream.archmind.chat.application.port.out.GroundedChatModelPort;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalResult;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public final class GroundedAnswerComposer {

    static final String INSUFFICIENT_DATA = "Недостаточно данных для подтверждённого ответа.";

    private final GroundedChatModelPort model;
    private final GroundedAnswerValidator validator;

    @Autowired
    public GroundedAnswerComposer(ObjectProvider<GroundedChatModelPort> models) {
        this(models.getIfAvailable());
    }

    GroundedAnswerComposer(GroundedChatModelPort model) {
        this.model = model;
        this.validator = new GroundedAnswerValidator();
    }

    AnswerMaterial composeExplanation(
            String question,
            String responseLocale,
            List<RetrievalResult> results,
            List<GroundingPath> paths,
            Map<UUID, String> selectedServices) {
        if (results.isEmpty()) {
            return AnswerMaterial.insufficient();
        }
        if (model == null) {
            throw new ChatProviderException("The approved chat-model deployment is not configured");
        }
        Map<String, RetrievalEvidence> evidence = new LinkedHashMap<>();
        List<GroundingItem> context = results.stream().map(result -> {
            List<String> evidenceIds = result.evidence().stream()
                    .map(item -> item.evidenceId().toString())
                    .toList();
            List<GroundingSource> sources = result.evidence().stream()
                    .map(item -> new GroundingSource(
                            item.evidenceId().toString(),
                            item.repositoryId(),
                            item.repository(),
                            item.filePath(),
                            item.startLine(),
                            item.endLine(),
                            item.commitSha(),
                            item.analyzer(),
                            item.confidence()))
                    .toList();
            result.evidence().forEach(item -> evidence.putIfAbsent(item.evidenceId().toString(), item));
            return new GroundingItem(
                    result.key(),
                    result.serviceId(),
                    selectedServices.get(result.serviceId()),
                    result.type().name(),
                    result.score(),
                    result.title(),
                    result.content(),
                    evidenceIds,
                    sources,
                    result.relation());
        }).toList();
        GroundedModelResponse generated =
                model.answer(new GroundedModelRequest(question, responseLocale, context, paths));
        ValidationResult validated = validator.validate(generated, context, evidence);
        if (!paths.isEmpty()) {
            validated = retainCompleteOrderedPaths(validated, paths, evidence);
        }
        if (validated.claims().isEmpty() || validated.evidence().isEmpty()) {
            return AnswerMaterial.insufficient();
        }
        String text = validated.claims().stream()
                .map(GroundedClaim::text)
                .map(GroundedAnswerComposer::sentence)
                .collect(Collectors.joining("\n"));
        return text.isBlank()
                ? AnswerMaterial.insufficient()
                : new AnswerMaterial(
                        text,
                        validated.evidence(),
                        validated.claims().stream()
                                .map(GroundedClaim::relation)
                                .filter(Objects::nonNull)
                                .map(GroundedRelationClaim::relationId)
                                .collect(Collectors.toCollection(LinkedHashSet::new)));
    }

    private static ValidationResult retainCompleteOrderedPaths(
            ValidationResult validated,
            List<GroundingPath> paths,
            Map<String, RetrievalEvidence> suppliedEvidence) {
        List<GroundedClaim> accepted = new ArrayList<>();
        for (GroundingPath path : paths) {
            List<GroundedClaim> claims = validated.claims().stream()
                    .filter(claim -> path.id().equals(claim.pathId()))
                    .toList();
            List<String> claimedSteps = claims.stream()
                    .map(GroundedClaim::relation)
                    .filter(Objects::nonNull)
                    .map(GroundedRelationClaim::relationId)
                    .toList();
            if (claims.size() == path.orderedStepIds().size()
                    && claimedSteps.equals(path.orderedStepIds())) {
                accepted.addAll(claims);
            }
        }
        if (accepted.isEmpty()) {
            return new ValidationResult(List.of(), List.of());
        }
        Map<String, RetrievalEvidence> cited = new LinkedHashMap<>();
        accepted.stream()
                .flatMap(claim -> claim.evidenceIds().stream())
                .forEach(id -> cited.putIfAbsent(id, suppliedEvidence.get(id)));
        cited.values().removeIf(Objects::isNull);
        return new ValidationResult(accepted, List.copyOf(cited.values()));
    }

    static String sentence(String text) {
        String value = text == null ? "" : text.strip();
        if (value.isBlank() || value.matches("(?s).*[.!?]$")) {
            return value;
        }
        return value + ".";
    }

    record AnswerMaterial(
            String text,
            List<RetrievalEvidence> evidence,
            Set<String> relationIds) {

        AnswerMaterial {
            evidence = List.copyOf(evidence);
            relationIds = Set.copyOf(relationIds);
        }

        static AnswerMaterial insufficient() {
            return new AnswerMaterial(INSUFFICIENT_DATA, List.of(), Set.of());
        }
    }
}
