package kz.kazdream.archmind.environment.application.port.out;

import kz.kazdream.archmind.environment.domain.Binding;

public interface SelectorValidator {
    boolean supports(String capability);
    void validate(Binding binding);
}
