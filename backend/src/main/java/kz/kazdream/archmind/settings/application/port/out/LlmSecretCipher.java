package kz.kazdream.archmind.settings.application.port.out;

import java.util.Map;

public interface LlmSecretCipher {

    boolean available();

    String encrypt(Map<String, String> secrets);

    Map<String, String> decrypt(String encryptedSecrets);
}

