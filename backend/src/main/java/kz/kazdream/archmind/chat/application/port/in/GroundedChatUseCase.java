package kz.kazdream.archmind.chat.application.port.in;

import java.util.UUID;
import kz.kazdream.archmind.chat.application.ChatCommand;
import kz.kazdream.archmind.chat.domain.ChatAnswer;
import kz.kazdream.archmind.chat.domain.ChatSessionHistory;

public interface GroundedChatUseCase {

    ChatAnswer ask(ChatCommand command);

    ChatSessionHistory history(UUID sessionId);
}
