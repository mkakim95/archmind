package kz.kazdream.archmind.settings.application.port.in;

import java.util.Optional;
import kz.kazdream.archmind.settings.application.LlmSettingsCommand;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;
import kz.kazdream.archmind.settings.domain.LlmConnectionTestResult;
import kz.kazdream.archmind.settings.domain.LlmModelList;
import kz.kazdream.archmind.settings.domain.LlmSettingsView;

public interface LlmSettingsUseCase {

    LlmSettingsView view();

    LlmSettingsView save(LlmSettingsCommand command);

    LlmConnectionTestResult test(LlmSettingsCommand command);

    LlmModelList discoverModels(LlmSettingsCommand command);

    Optional<ResolvedLlmSettings> active();
}
