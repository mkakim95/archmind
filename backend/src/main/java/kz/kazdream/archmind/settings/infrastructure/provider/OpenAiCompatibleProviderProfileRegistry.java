package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public final class OpenAiCompatibleProviderProfileRegistry {

    private final Map<String, OpenAiCompatibleProviderProfile> profilesByProviderId;

    public static OpenAiCompatibleProviderProfileRegistry builtIn() {
        return new OpenAiCompatibleProviderProfileRegistry(
                List.of(new BuiltInOpenAiCompatibleProviderContributor()));
    }

    public OpenAiCompatibleProviderProfileRegistry(
            List<OpenAiCompatibleProviderContributor> contributors) {
        Map<String, OpenAiCompatibleProviderProfile> indexed = new LinkedHashMap<>();
        contributors.stream()
                .flatMap(contributor -> contributor.openAiCompatibleContributions().stream())
                .map(OpenAiCompatibleProviderContribution::profile)
                .sorted(Comparator.comparing(OpenAiCompatibleProviderProfile::providerId))
                .forEach(profile -> {
                    OpenAiCompatibleProviderProfile existing =
                            indexed.putIfAbsent(profile.providerId(), profile);
                    if (existing != null) {
                        throw new IllegalStateException(
                                "multiple OpenAI-compatible profiles use provider id "
                                        + profile.providerId());
                    }
                });
        profilesByProviderId = Map.copyOf(indexed);
    }

    OpenAiCompatibleProviderProfile require(String providerId) {
        OpenAiCompatibleProviderProfile profile = profilesByProviderId.get(providerId);
        if (profile == null) {
            throw new IllegalStateException(
                    "no OpenAI-compatible profile is registered for provider " + providerId);
        }
        return profile;
    }
}
