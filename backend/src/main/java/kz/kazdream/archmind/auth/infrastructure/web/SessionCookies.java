package kz.kazdream.archmind.auth.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import org.springframework.http.ResponseCookie;

/**
 * Reads and writes the session cookie.
 *
 * <p>The token lives in an {@code HttpOnly} cookie so a script injected into the
 * page cannot read it, and in a {@code SameSite=Strict} one so a third-party
 * site cannot make the browser spend it — which is what stands in for a CSRF
 * token here. {@code Secure} follows the scheme of the request so a plain-HTTP
 * development instance still works while a TLS deployment never sends the token
 * in clear.
 */
final class SessionCookies {

    static final String NAME = "ARCHMIND_SESSION";

    private SessionCookies() {}

    static String read(HttpServletRequest request) {
        jakarta.servlet.http.Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (jakarta.servlet.http.Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    static ResponseCookie issue(HttpServletRequest request, String token, Duration ttl) {
        return base(request).value(token).maxAge(ttl).build();
    }

    /** Same attributes with an immediate expiry, which is what actually removes it. */
    static ResponseCookie clear(HttpServletRequest request) {
        return base(request).value("").maxAge(Duration.ZERO).build();
    }

    private static ResponseCookie.ResponseCookieBuilder base(HttpServletRequest request) {
        return ResponseCookie.from(NAME)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Strict")
                .path(path(request));
    }

    /**
     * Scopes the cookie to this application. Under a context path the browser
     * must not offer the token to a neighbouring application on the same host.
     */
    private static String path(HttpServletRequest request) {
        String contextPath = request.getContextPath();
        return contextPath == null || contextPath.isBlank() ? "/" : contextPath;
    }
}
