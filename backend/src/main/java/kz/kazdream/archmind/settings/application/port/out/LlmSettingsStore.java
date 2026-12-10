package kz.kazdream.archmind.settings.application.port.out;

import java.util.Optional;

public interface LlmSettingsStore {

    Optional<StoredLlmSettings> load();

    StoredLlmSettings save(StoredLlmSettings settings, long expectedVersion);
}

