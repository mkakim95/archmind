package kz.kazdream.archmind.chat.application.port.in;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.chat.application.ChatCommand;
import kz.kazdream.archmind.chat.domain.ChatAnswer;
import kz.kazdream.archmind.chat.domain.ChatSessionHistory;
import kz.kazdream.archmind.chat.domain.ChatSessionSummary;

public interface GroundedChatUseCase {

    ChatAnswer ask(ChatCommand command);

    List<ChatSessionSummary> sessions(int offset, int limit);

    ChatSessionHistory history(UUID sessionId);
}
