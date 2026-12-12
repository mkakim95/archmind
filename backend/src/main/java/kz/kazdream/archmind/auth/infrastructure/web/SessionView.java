package kz.kazdream.archmind.auth.infrastructure.web;

import java.time.Instant;

/**
 * What the interface is told about the current session. The token is absent by
 * design: it travels only in the {@code HttpOnly} cookie, so a script on the
 * page can learn that somebody is signed in without being able to replay it.
 */
public record SessionView(boolean authenticated, String username, Instant expiresAt, boolean discoveryAdmin) {

    static SessionView anonymous() {
        return new SessionView(false, null, null, false);
    }
}
