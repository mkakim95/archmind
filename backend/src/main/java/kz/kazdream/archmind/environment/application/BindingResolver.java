package kz.kazdream.archmind.environment.application;

import java.util.List;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.environment.domain.InputRevision;
import org.springframework.stereotype.Service;

@Service
public class BindingResolver {
    public interface Inputs {
        List<InputRevision> published(Binding binding);
    }

    public static final class IncompleteInput extends RuntimeException {
        public IncompleteInput() {
            super("Environment input is unavailable or unpublished");
        }
    }

    private final Inputs inputs;

    public BindingResolver(Inputs inputs) {
        this.inputs = inputs;
    }

    /** Application first, then deployment. Never substitute an unbound or partially published source. */
    public List<InputRevision> resolve(Binding binding) {
        var pair = inputs.published(binding);
        if (pair.size() != 2 || !binding.applicationRepo().equals(pair.getFirst().repositoryId())
                || !binding.deploymentRepo().equals(pair.getLast().repositoryId())) {
            throw new IncompleteInput();
        }
        return List.copyOf(pair);
    }
}
