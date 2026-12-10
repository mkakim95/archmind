package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.UpdateServiceCommand;

/**
 * @param providerProjectId optional; when omitted the provider resolves it from
 *     {@code repositoryUrl}
 * @param groupId optional; when omitted the service stays outside every group
 */
public record UpdateServiceRequest(
        @NotBlank @Size(max = 255) String name,
        @NotBlank String provider,
        @NotBlank String repositoryUrl,
        @Positive Long providerProjectId,
        @NotBlank @Size(max = 255) String indexedBranch,
        UUID groupId,
        @NotNull Boolean active) {

    UpdateServiceCommand toCommand() {
        return new UpdateServiceCommand(
                name,
                provider,
                repositoryUrl,
                providerProjectId,
                indexedBranch,
                groupId,
                active);
    }
}
