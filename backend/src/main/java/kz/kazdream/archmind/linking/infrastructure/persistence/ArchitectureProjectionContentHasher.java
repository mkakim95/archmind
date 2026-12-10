package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.linking.domain.InteractionSupport;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;
import kz.kazdream.archmind.linking.domain.StableHash;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.SerializationFeature;

final class ArchitectureProjectionContentHasher {

    private static final Comparator<InteractionSupport> SUPPORT_ORDER = Comparator
            .comparing((InteractionSupport support) -> support.kind().name())
            .thenComparing(InteractionSupport::id)
            .thenComparing(InteractionSupport::role);

    private final ObjectWriter canonicalJson;

    ArchitectureProjectionContentHasher(ObjectMapper objectMapper) {
        this.canonicalJson = objectMapper.writer(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }

    String hash(List<ResolvedInteraction> interactions) {
        List<Map<String, Object>> content = interactions.stream()
                .sorted(Comparator.comparing(ResolvedInteraction::stableKey)
                        .thenComparing(ResolvedInteraction::id))
                .map(this::interactionContent)
                .toList();
        try {
            return StableHash.sha256(canonicalJson.writeValueAsString(content));
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "projection attributes are not JSON serializable", exception);
        }
    }

    private Map<String, Object> interactionContent(ResolvedInteraction interaction) {
        Map<String, Object> resource = new LinkedHashMap<>();
        resource.put("id", interaction.resource().id().toString());
        resource.put("kind", interaction.resource().kind().value());
        resource.put("namespaceKey", interaction.resource().namespaceKey());
        resource.put("canonicalKey", interaction.resource().canonicalKey());
        resource.put("displayName", interaction.resource().displayName());
        resource.put("attributes", interaction.resource().attributes());

        List<Map<String, String>> support = interaction.support().stream()
                .sorted(SUPPORT_ORDER)
                .map(this::supportContent)
                .distinct()
                .toList();

        Map<String, Object> content = new LinkedHashMap<>();
        content.put("id", interaction.id().toString());
        content.put("serviceId", interaction.serviceId().toString());
        content.put("resource", resource);
        content.put("interactionType", interaction.interactionType());
        content.put("status", interaction.status().name());
        content.put("confidence", interaction.confidence());
        content.put("stableKey", interaction.stableKey());
        content.put("resolverName", interaction.resolverName());
        content.put("resolverVersion", interaction.resolverVersion());
        content.put("requiredEvidenceRoles", interaction.requiredEvidenceRoles().stream()
                .sorted()
                .toList());
        content.put("attributes", interaction.attributes());
        content.put("support", support);
        return content;
    }

    private Map<String, String> supportContent(InteractionSupport support) {
        Map<String, String> content = new LinkedHashMap<>();
        content.put("kind", support.kind().name());
        content.put("id", support.id().toString());
        content.put("role", support.role());
        return content;
    }
}
