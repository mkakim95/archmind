package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.List;

public record OpenAiCompatibleProviderProfile(
        String providerId,
        String defaultTokenLimitParameter,
        List<OpenAiCompatibleRequestHeader> headers,
        List<OpenAiCompatibleRequestParameter> parameters) {

    public OpenAiCompatibleProviderProfile {
        if (providerId == null || providerId.isBlank()) {
            throw new IllegalArgumentException("provider id must not be blank");
        }
        if (defaultTokenLimitParameter == null || defaultTokenLimitParameter.isBlank()) {
            throw new IllegalArgumentException(
                    "default token-limit parameter must not be blank");
        }
        headers = headers == null ? List.of() : List.copyOf(headers);
        parameters = parameters == null ? List.of() : List.copyOf(parameters);
    }

    public OpenAiCompatibleProviderProfile(
            String providerId,
            String defaultTokenLimitParameter,
            List<OpenAiCompatibleRequestHeader> headers) {
        this(providerId, defaultTokenLimitParameter, headers, List.of());
    }
}
