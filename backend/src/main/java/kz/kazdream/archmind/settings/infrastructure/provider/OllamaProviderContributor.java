package kz.kazdream.archmind.settings.infrastructure.provider;

import static kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol.OLLAMA_CHAT;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
final class OllamaProviderContributor implements LlmProviderContributor {

    @Override
    public List<LlmProviderContribution> contributions() {
        return List.of(new LlmProviderContribution(
                100,
                LlmProviderFields.provider(
                        "ollama",
                        "Ollama",
                        "Local Ollama server. No API key is required.",
                        "https://docs.ollama.com/api/chat",
                        OLLAMA_CHAT,
                        LlmProviderFields.localFields(
                                "http://localhost:11434",
                                "JSON_SCHEMA"))));
    }
}
