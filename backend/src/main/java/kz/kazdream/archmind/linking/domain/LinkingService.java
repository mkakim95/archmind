package kz.kazdream.archmind.linking.domain;

import java.util.UUID;
import java.util.Set;

public record LinkingService(
        UUID id,
        String stableKey,
        String displayName,
        Set<String> aliases) {

    public LinkingService {
        if (id == null || stableKey == null || stableKey.isBlank()
                || displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("linking service is invalid");
        }
        aliases = aliases == null ? Set.of() : Set.copyOf(aliases);
    }
}
