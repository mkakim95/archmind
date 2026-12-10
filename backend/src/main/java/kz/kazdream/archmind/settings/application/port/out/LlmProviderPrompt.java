package kz.kazdream.archmind.settings.application.port.out;

public record LlmProviderPrompt(
        String systemMessage,
        String userMessage,
        String jsonSchema,
        int maxOutputTokens) {}

