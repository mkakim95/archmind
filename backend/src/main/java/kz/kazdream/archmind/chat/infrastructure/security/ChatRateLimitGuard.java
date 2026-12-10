package kz.kazdream.archmind.chat.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;
import kz.kazdream.archmind.chat.application.ChatRateLimitedException;
import kz.kazdream.archmind.infrastructure.ratelimit.RateLimitDecision;
import kz.kazdream.archmind.infrastructure.ratelimit.RateLimiter;
import org.springframework.stereotype.Component;

/**
 * Refuses a chat turn before it can reach retrieval or the chat model.
 *
 * <p>Two limits apply. The per-client one keeps a single caller from monopolizing
 * the endpoint; the deployment-wide one is the spend ceiling, and it holds even
 * when the client key is worthless — the address is only as trustworthy as the
 * proxy in front of the application, and a session identifier is chosen by the
 * caller and can be rotated at will, so neither can be the only defence.
 */
@Component
public final class ChatRateLimitGuard {

    private static final String CLIENT_KEY_PREFIX = "chat:client:";

    private static final String DEPLOYMENT_KEY = "chat:deployment";

    private static final String UNKNOWN_CLIENT = "unknown";

    private final RateLimiter limiter;

    private final ChatRateLimitProperties properties;

    public ChatRateLimitGuard(RateLimiter limiter, ChatRateLimitProperties properties) {
        this.limiter = limiter;
        this.properties = properties;
    }

    public void admit(HttpServletRequest request) {
        if (!properties.enabled()) {
            return;
        }
        // Charged in this order so a client that is over its own limit cannot spend the
        // deployment quota on turns it was never going to be allowed to make.
        RateLimitDecision client = limiter.tryConsume(
                CLIENT_KEY_PREFIX + clientKey(request), properties.perClient());
        if (!client.allowed()) {
            throw new ChatRateLimitedException(
                    "CHAT_RATE_LIMITED",
                    "Too many chat requests from this client",
                    client.retryAfter());
        }
        RateLimitDecision deployment = limiter.tryConsume(DEPLOYMENT_KEY, properties.global());
        if (!deployment.allowed()) {
            throw new ChatRateLimitedException(
                    "CHAT_QUOTA_EXCEEDED",
                    "The chat request quota of this deployment is exhausted",
                    deployment.retryAfter());
        }
    }

    /**
     * Remote address as the servlet container reports it. With
     * {@code server.forward-headers-strategy: framework} that is the address the
     * trusted proxy forwarded, and without a proxy it is the socket peer.
     */
    private static String clientKey(HttpServletRequest request) {
        String address = request.getRemoteAddr();
        return address == null || address.isBlank() ? UNKNOWN_CLIENT : address;
    }
}
