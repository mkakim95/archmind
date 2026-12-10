package kz.kazdream.archmind.settings.infrastructure.provider;

import static kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol.ANTHROPIC_MESSAGES;

import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
final class AnthropicProviderContributor implements LlmProviderContributor {

    @Override
    public List<LlmProviderContribution> contributions() {
        return List.of(new LlmProviderContribution(
                300,
                LlmProviderFields.provider(
                        "anthropic",
                        "Anthropic",
                        "Claude Messages API using x-api-key authentication.",
                        "https://platform.claude.com/docs/en/api/messages",
                        ANTHROPIC_MESSAGES,
                        LlmProviderFields.anthropicFields(),
                        Set.of("tokenLimitParameter"))));
    }
}
