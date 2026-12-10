package kz.kazdream.archmind.chat.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.chat.application.port.in.GroundedChatUseCase;
import kz.kazdream.archmind.chat.domain.ChatAnswer;
import kz.kazdream.archmind.chat.domain.ChatSessionHistory;
import kz.kazdream.archmind.chat.domain.ChatSessionSummary;
import kz.kazdream.archmind.chat.infrastructure.security.ChatRateLimitGuard;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/chat")
public class GroundedChatController {

    private final GroundedChatUseCase chat;

    private final ChatRateLimitGuard rateLimit;

    public GroundedChatController(GroundedChatUseCase chat, ChatRateLimitGuard rateLimit) {
        this.chat = chat;
        this.rateLimit = rateLimit;
    }

    @PostMapping({"", "/messages"})
    public ChatAnswer ask(@Valid @RequestBody AskChatRequest request, HttpServletRequest httpRequest) {
        rateLimit.admit(httpRequest);
        return chat.ask(request.toCommand());
    }

    @GetMapping("/sessions")
    public List<ChatSessionSummary> sessions(
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "30") int limit) {
        return chat.sessions(offset, limit);
    }

    @GetMapping("/sessions/{sessionId}")
    public ChatSessionHistory history(@PathVariable UUID sessionId) {
        return chat.history(sessionId);
    }
}
