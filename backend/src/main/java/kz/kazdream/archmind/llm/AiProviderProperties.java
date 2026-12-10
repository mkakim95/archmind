package kz.kazdream.archmind.llm;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * External model configuration. Step 7 owns the stricter embedding execution
 * contract in {@link EmbeddingProperties}; this record retains the shared chat
 * and credential view for later chat implementation.
 */
@ConfigurationProperties(prefix = "archmind.ai")
public record AiProviderProperties(Model chat, Model embedding) {

    public AiProviderProperties {
        chat = chat == null ? Model.empty() : chat;
        embedding = embedding == null ? Model.empty() : embedding;
    }

    public record Model(String provider, String model, String apiKey) {

        public Model {
            provider = provider == null ? "" : provider;
            model = model == null ? "" : model;
            apiKey = apiKey == null ? "" : apiKey;
        }

        private static Model empty() {
            return new Model("", "", "");
        }

        @Override
        public String toString() {
            return "Model[provider=" + provider + ", model=" + model + ", apiKey=<redacted>]";
        }
    }
}
