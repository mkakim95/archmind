package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import jakarta.validation.constraints.NotNull;

public record ChangeActivationRequest(@NotNull Boolean active) {}
