package kz.kazdream.archmind.environment.infrastructure;

import java.util.HashSet;
import java.util.List;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("archmind.environment")
public record EnvironmentProperties(boolean enabled, List<Source> deploymentSources, List<Binding> bindings) {
    public record Source(SourceProvider provider, long projectId) {
        public Source {
            if (provider == null || projectId < 1) throw new IllegalArgumentException("Invalid deployment source");
        }
    }

    public EnvironmentProperties {
        deploymentSources = deploymentSources == null ? List.of() : List.copyOf(deploymentSources);
        bindings = bindings == null ? List.of() : List.copyOf(bindings);
        if (new HashSet<>(deploymentSources).size() != deploymentSources.size()
                || bindings.stream().map(Binding::id).distinct().count() != bindings.size()
                || bindings.stream().map(b -> b.applicationService() + "/" + b.environment()).distinct().count()
                != bindings.size()) {
            throw new IllegalArgumentException("Duplicate deployment source or binding");
        }
    }

    /** Deployment isolation remains in force when environment reads and refreshes are switched off. */
    public boolean deploymentOnly(SourceProvider provider, long projectId) {
        return deploymentSources.contains(new Source(provider, projectId));
    }
}
