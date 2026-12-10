package kz.kazdream.archmind.chat.application;

import java.util.List;

public record GroundedModelRequest(
        String question,
        String responseLocale,
        List<GroundingItem> context,
        List<GroundingPath> paths,
        List<ConversationTurn> conversation) {

    public GroundedModelRequest(String question, List<GroundingItem> context) {
        this(question, "und", context, List.of(), List.of());
    }

    public GroundedModelRequest(
            String question,
            String responseLocale,
            List<GroundingItem> context) {
        this(question, responseLocale, context, List.of(), List.of());
    }

    public GroundedModelRequest {
        responseLocale = responseLocale == null || responseLocale.isBlank()
                ? "und"
                : responseLocale.strip();
        context = List.copyOf(context);
        conversation = List.copyOf(conversation);
        paths = paths == null ? List.of() : List.copyOf(paths);
    }
}
