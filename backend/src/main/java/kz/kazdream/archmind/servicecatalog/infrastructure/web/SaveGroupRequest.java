package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.SaveGroupCommand;

/**
 * @param parentGroupId optional; when omitted the group becomes top level
 */
public record SaveGroupRequest(@NotBlank @Size(max = 255) String name, UUID parentGroupId) {

    SaveGroupCommand toCommand() {
        return new SaveGroupCommand(name, parentGroupId);
    }
}
