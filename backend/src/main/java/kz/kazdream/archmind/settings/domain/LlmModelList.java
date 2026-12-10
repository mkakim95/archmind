package kz.kazdream.archmind.settings.domain;

import java.util.List;

public record LlmModelList(List<String> models) {

    public LlmModelList {
        models = models == null ? List.of() : List.copyOf(models);
    }
}

