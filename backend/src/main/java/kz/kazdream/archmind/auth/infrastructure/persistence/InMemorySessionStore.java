package kz.kazdream.archmind.auth.infrastructure.persistence;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import kz.kazdream.archmind.auth.application.port.out.SessionStore;
import kz.kazdream.archmind.auth.domain.AuthSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Process-local session table, following the same trade as the in-memory rate
 * limiter: no shared store to operate, at the cost of sessions that do not
 * outlive a restart and are not visible to other replicas. Operators simply sign
 * in again. A deployment that needs sticky-free replicas replaces this bean.
 *
 * <p>Expired entries are dropped on read and swept when the table grows, so an
 * abandoned session frees its slot without a background thread. If the table is
 * ever full of live sessions, further sign-ins are refused rather than evicting
 * somebody's working session at random.
 */
@Component
public class InMemorySessionStore implements SessionStore {

    private static final Logger LOGGER = LoggerFactory.getLogger(InMemorySessionStore.class);

    private static final int DEFAULT_MAX_SESSIONS = 10_000;

    private final ConcurrentMap<String, AuthSession> sessions = new ConcurrentHashMap<>();

    private final Clock clock;

    private final int maxSessions;

    @Autowired
    public InMemorySessionStore(Clock clock) {
        this(clock, DEFAULT_MAX_SESSIONS);
    }

    /** Visible for tests that need to reach the session bound without ten thousand sign-ins. */
    InMemorySessionStore(Clock clock, int maxSessions) {
        if (maxSessions < 1) {
            throw new IllegalArgumentException("session store must hold at least one session");
        }
        this.clock = clock;
        this.maxSessions = maxSessions;
    }

    @Override
    public void save(AuthSession session) {
        // A renewal of a session already in the table never counts against the bound.
        if (!sessions.containsKey(session.token()) && !hasRoom()) {
            throw new IllegalStateException(
                    "the session table is full; no further sign-ins can be accepted");
        }
        sessions.put(session.token(), session);
    }

    @Override
    public Optional<AuthSession> find(String token) {
        AuthSession session = sessions.get(token);
        if (session == null) {
            return Optional.empty();
        }
        if (session.expiredAt(clock.instant())) {
            // Conditional removal: a session renewed between the read and the remove keeps
            // the newer expiry instead of being signed out by this lookup.
            sessions.remove(token, session);
            return Optional.empty();
        }
        return Optional.of(session);
    }

    @Override
    public void delete(String token) {
        sessions.remove(token);
    }

    /** Number of sessions currently held. Visible for tests. */
    int size() {
        return sessions.size();
    }

    private boolean hasRoom() {
        if (sessions.size() < maxSessions) {
            return true;
        }
        Instant now = clock.instant();
        sessions.forEach((token, session) -> {
            if (session.expiredAt(now)) {
                sessions.remove(token, session);
            }
        });
        if (sessions.size() < maxSessions) {
            return true;
        }
        LOGGER.warn("Session table holds {} live sessions and cannot accept another sign-in", maxSessions);
        return false;
    }
}
