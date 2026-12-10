package kz.kazdream.archmind.settings.infrastructure.provider;

import static kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol.AZURE_OPENAI_CHAT_COMPLETIONS;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
final class AzureOpenAiProviderContributor implements LlmProviderContributor {

    @Override
    public List<LlmProviderContribution> contributions() {
        return List.of(new LlmProviderContribution(
                1400,
                LlmProviderFields.provider(
                        "azure-openai",
                        "Azure OpenAI",
                        "Azure deployment-scoped Chat Completions using an API key.",
                        "https://learn.microsoft.com/azure/ai-foundry/openai/reference",
                        AZURE_OPENAI_CHAT_COMPLETIONS,
                        LlmProviderFields.azureFields())));
    }
}
