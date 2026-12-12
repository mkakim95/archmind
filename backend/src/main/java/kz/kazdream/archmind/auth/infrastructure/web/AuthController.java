package kz.kazdream.archmind.auth.infrastructure.web;

import kz.kazdream.archmind.auth.application.DiscoveryAccess;
import org.springframework.beans.factory.annotation.Autowired;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import java.time.Instant;
import kz.kazdream.archmind.auth.AuthProperties;
import kz.kazdream.archmind.auth.application.AuthenticationService;
import kz.kazdream.archmind.auth.domain.AuthSession;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sign-in, sign-out, and the session probe the interface calls on startup to
 * decide whether to show the application or the sign-in page.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthenticationService authentication;

    private final AuthProperties properties;

    private final DiscoveryAccess access;

    @Autowired
    public AuthController(AuthenticationService authentication, AuthProperties properties, DiscoveryAccess access) {
        this.authentication = authentication;
        this.properties = properties;
        this.access = access;
    }

    AuthController(AuthenticationService authentication, AuthProperties properties) {
        this(authentication, properties, null);
    }

    @PostMapping("/login")
    ResponseEntity<SessionView> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest) {
        AuthSession session = authentication.login(
                request.username(), request.password(), clientKey(servletRequest));
        Duration ttl = Duration.between(Instant.now(), session.expiresAt());
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.SET_COOKIE,
                        SessionCookies.issue(servletRequest, session.token(), ttl).toString())
                .body(view(session));
    }

    /**
     * Ends the session and clears the cookie. Deliberately reachable without a
     * live session: a browser holding a token the server already forgot still
     * needs a way to be told to drop it.
     */
    @PostMapping("/logout")
    ResponseEntity<SessionView> logout(HttpServletRequest servletRequest) {
        authentication.logout(SessionCookies.read(servletRequest));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, SessionCookies.clear(servletRequest).toString())
                .body(SessionView.anonymous());
    }

    /**
     * The current session. The filter has already refused anonymous callers
     * unless authentication is switched off, in which case the interface is told
     * it may proceed without signing in.
     */
    @GetMapping("/session")
    SessionView session(HttpServletRequest servletRequest) {
        Object attribute = servletRequest.getAttribute(AuthenticationFilter.SESSION_ATTRIBUTE);
        if (attribute instanceof AuthSession session) {
            return view(session);
        }
        return properties.enabled()
                ? SessionView.anonymous()
                : new SessionView(true, properties.username(), null, false);
    }

    private SessionView view(AuthSession session) {
        return new SessionView(true, session.username(), session.expiresAt(), access != null && access.canDiscover(session));
    }

    /**
     * Remote address as the servlet container reports it, used only to throttle
     * sign-in attempts. With {@code server.forward-headers-strategy: framework}
     * that is the address the trusted proxy forwarded.
     */
    private static String clientKey(HttpServletRequest request) {
        String address = request.getRemoteAddr();
        return address == null || address.isBlank() ? "unknown" : address;
    }
}
