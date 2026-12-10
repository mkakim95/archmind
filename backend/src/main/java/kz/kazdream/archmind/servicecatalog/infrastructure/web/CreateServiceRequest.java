package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;

/**
 * @param providerProjectId optional; when omitted the provider resolves it from
 *     {@code repositoryUrl}
 * @param groupId optional; when omitted the service stays outside every group
 */
public record CreateServiceRequest(
        @NotBlank @Size(max = 255) String name,
        @NotBlank String provider,
        @NotBlank String repositoryUrl,
        @Positive Long providerProjectId,
        @NotBlank @Size(max = 255) String indexedBranch,
        UUID groupId,
        Boolean active) {

    RegisterServiceCommand toCommand() {
        return new RegisterServiceCommand(
                name,
                provider,
                repositoryUrl,
                providerProjectId,
                indexedBranch,
                groupId,
                active == null || active);
    }
}
