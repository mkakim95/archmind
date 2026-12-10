package kz.kazdream.archmind.settings.application.port.out;

import java.util.List;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;

public interface LlmProviderAdapter {

    LlmApiProtocol protocol();

    String complete(ResolvedLlmSettings settings, LlmProviderPrompt prompt);

    List<String> discoverModels(ResolvedLlmSettings settings);
}

