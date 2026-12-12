package kz.kazdream.archmind.chat.infrastructure.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.chat.application.ChatCommand;

public record AskChatRequest(
        @Null String environment, @Null String revision,
        UUID sessionId,
        @NotBlank @Size(max = 8_000) String question,
        @NotEmpty @Size(max = 50) List<@NotNull UUID> serviceIds,
        @Size(max = 35)
                @Pattern(regexp = "^[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*$")
                String responseLocale) {

    ChatCommand toCommand() {
        return new ChatCommand(
                sessionId, question, new LinkedHashSet<>(serviceIds), responseLocale);
    }
}
