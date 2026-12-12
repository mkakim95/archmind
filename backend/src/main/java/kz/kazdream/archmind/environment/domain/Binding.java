package kz.kazdream.archmind.environment.domain;

import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.ContentDigest;

public record Binding(UUID id, String environment, UUID applicationService, UUID applicationRepo,
                      UUID deploymentService, UUID deploymentRepo, String capability,
                      Map<String, String> selectors) {
    public Binding {
        Objects.requireNonNull(id);
        Objects.requireNonNull(applicationService);
        Objects.requireNonNull(applicationRepo);
        Objects.requireNonNull(deploymentService);
        Objects.requireNonNull(deploymentRepo);
        selectors = Map.copyOf(selectors);
        if (environment == null || !environment.matches("[a-z0-9][a-z0-9_-]{0,62}")
                || capability == null || !capability.matches("[a-z][a-z0-9_.-]{0,63}")
                || applicationService.equals(deploymentService) || applicationRepo.equals(deploymentRepo)
                || selectors.size() > 32 || selectors.entrySet().stream().anyMatch(e ->
                !e.getKey().matches("[A-Za-z][A-Za-z0-9_-]{0,63}") || e.getValue().length() > 2048)) {
            throw new IllegalArgumentException("Invalid environment binding");
        }
    }

    public String digest() {
        var material = new StringBuilder();
        AnalysisInput.append(material, id.toString(), environment, applicationService.toString(),
                applicationRepo.toString(), deploymentService.toString(), deploymentRepo.toString(), capability);
        new TreeMap<>(selectors).forEach((key, value) -> AnalysisInput.append(material, key, value));
        return ContentDigest.sha256(material.toString());
    }
}
