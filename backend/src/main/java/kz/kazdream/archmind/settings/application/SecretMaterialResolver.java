package kz.kazdream.archmind.settings.application;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.application.port.out.LlmSecretCipher;
import kz.kazdream.archmind.settings.application.port.out.StoredLlmSettings;
import kz.kazdream.archmind.settings.domain.LlmProviderField;

final class SecretMaterialResolver {

    private final LlmSecretCipher secretCipher;

    SecretMaterialResolver(LlmSecretCipher secretCipher) {
        this.secretCipher = secretCipher;
    }

    boolean available() {
        return secretCipher.available();
    }

    boolean readable(StoredLlmSettings settings) {
        if (settings.encryptedSecrets() == null || settings.encryptedSecrets().isBlank()) {
            return false;
        }
        try {
            return secretCipher.decrypt(settings.encryptedSecrets())
                    .keySet()
                    .containsAll(settings.secretKeys());
        } catch (LlmSettingsException exception) {
            return false;
        }
    }

    Map<String, String> decrypt(StoredLlmSettings settings) {
        return settings.secretKeys().isEmpty()
                ? Map.of()
                : secretCipher.decrypt(settings.encryptedSecrets());
    }

    Map<String, String> decrypt(SecretMaterial material) {
        return material.keys().isEmpty()
                ? Map.of()
                : secretCipher.decrypt(material.encrypted());
    }

    SecretMaterial resolve(
            LlmProviderDefinition provider,
            LlmSettingsCommand command,
            StoredLlmSettings current,
            boolean requireComplete) {
        Map<String, LlmProviderField> secretFields = provider.capability().fields().stream()
                .filter(LlmProviderField::secret)
                .collect(Collectors.toMap(LlmProviderField::key, Function.identity()));
        Map<String, String> errors = new LinkedHashMap<>();
        command.secrets().keySet().stream()
                .filter(key -> !secretFields.containsKey(key))
                .forEach(key -> errors.put(key, "This credential is not supported by the selected provider"));
        command.clearSecretKeys().stream()
                .filter(key -> !secretFields.containsKey(key))
                .forEach(key -> errors.put(key, "This credential is not supported by the selected provider"));

        boolean sameProvider = current != null && current.providerId().equals(provider.id());
        Set<String> resultingKeys = new LinkedHashSet<>(
                sameProvider ? current.secretKeys() : Set.of());
        Map<String, String> replacements = new LinkedHashMap<>();
        command.secrets().forEach((key, value) -> {
            String secret = value == null ? "" : value.strip();
            if (secret.isBlank()) {
                return;
            }
            if (secret.length() > 8192 || containsControl(secret)) {
                errors.put(key, "The credential contains invalid characters or is too long");
                return;
            }
            if (command.clearSecretKeys().contains(key)) {
                errors.put(key, "A credential cannot be replaced and removed in the same request");
                return;
            }
            replacements.put(key, secret);
            resultingKeys.add(key);
        });
        resultingKeys.removeAll(command.clearSecretKeys());
        if (requireComplete) {
            secretFields.values().stream()
                    .filter(LlmProviderField::required)
                    .filter(field -> !resultingKeys.contains(field.key()))
                    .forEach(field -> errors.put(field.key(), "This API key is required"));
        }
        if (!errors.isEmpty()) {
            throw validation(errors);
        }

        boolean unchanged = sameProvider
                && replacements.isEmpty()
                && command.clearSecretKeys().isEmpty();
        if (unchanged) {
            return new SecretMaterial(current.encryptedSecrets(), resultingKeys);
        }
        if (resultingKeys.isEmpty()) {
            return new SecretMaterial(null, Set.of());
        }
        Map<String, String> plaintext = new LinkedHashMap<>();
        Set<String> retainedCurrentKeys = new LinkedHashSet<>(
                sameProvider ? current.secretKeys() : Set.of());
        retainedCurrentKeys.removeAll(command.clearSecretKeys());
        retainedCurrentKeys.removeAll(replacements.keySet());
        if (!retainedCurrentKeys.isEmpty() && current.encryptedSecrets() != null) {
            Map<String, String> currentPlaintext =
                    secretCipher.decrypt(current.encryptedSecrets());
            retainedCurrentKeys.forEach(key -> {
                if (currentPlaintext.containsKey(key)) {
                    plaintext.put(key, currentPlaintext.get(key));
                }
            });
        }
        plaintext.putAll(replacements);
        command.clearSecretKeys().forEach(plaintext::remove);
        plaintext.keySet().retainAll(resultingKeys);
        return new SecretMaterial(secretCipher.encrypt(plaintext), plaintext.keySet());
    }

    private static boolean containsControl(String value) {
        return value.chars().anyMatch(character -> character < 0x20 || character == 0x7f);
    }

    private static LlmSettingsException validation(Map<String, String> errors) {
        return new LlmSettingsException(
                "LLM_SETTINGS_VALIDATION_FAILED",
                400,
                "The LLM configuration is invalid",
                errors);
    }

    record SecretMaterial(String encrypted, Set<String> keys) {

        SecretMaterial {
            keys = Set.copyOf(keys);
        }
    }
}
