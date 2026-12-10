package kz.kazdream.archmind.auth.application.port.out;

import java.util.Optional;
import kz.kazdream.archmind.auth.domain.AuthSession;

/**
 * Where live sessions are kept. The port exists so the process-local default can
 * be replaced by a shared store when a deployment runs more than one replica,
 * without the service or the filter changing.
 */
public interface SessionStore {

    void save(AuthSession session);

    /** The live session for {@code token}, or empty when it is unknown or expired. */
    Optional<AuthSession> find(String token);

    void delete(String token);
}
