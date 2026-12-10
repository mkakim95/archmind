package kz.kazdream.archmind.auth.infrastructure.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import kz.kazdream.archmind.auth.AuthProperties;
import kz.kazdream.archmind.auth.application.AuthenticationService;
import kz.kazdream.archmind.auth.domain.AuthSession;
import kz.kazdream.archmind.web.ApiError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * The single gate in front of every protected endpoint.
 *
 * <p>It runs as a plain servlet filter rather than a security framework because
 * the release contract for this artifact forbids shipping Spring Security. The
 * consequence is that authorization is decided in exactly one place — {@link
 * ProtectedPathPolicy} — instead of being spread across annotations, and that
 * place denies by default.
 *
 * <p>A rejected request is answered with the same JSON error body every other
 * endpoint returns, so the interface reports a lapsed session the way it reports
 * any other failure.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class AuthenticationFilter extends OncePerRequestFilter {

    /** Request attribute carrying the signed-in operator to anything downstream. */
    public static final String SESSION_ATTRIBUTE = "archmind.auth.session";

    private final AuthenticationService authentication;

    private final AuthProperties properties;

    private final ObjectMapper json;

    public AuthenticationFilter(
            AuthenticationService authentication,
            AuthProperties properties,
            ObjectMapper json) {
        this.authentication = authentication;
        this.properties = properties;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain)
            throws ServletException, IOException {
        Optional<AuthSession> session = authentication.resolve(SessionCookies.read(request));
        session.ifPresent(live -> request.setAttribute(SESSION_ATTRIBUTE, live));

        if (session.isEmpty() && properties.enabled() && ProtectedPathPolicy.requiresSession(pathOf(request))) {
            reject(request, response);
            return;
        }
        chain.doFilter(request, response);
    }

    /** Application-relative path, with the context path removed. */
    private static String pathOf(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (uri == null) {
            return "";
        }
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            String relative = uri.substring(contextPath.length());
            return relative.isEmpty() ? "/" : relative;
        }
        return uri;
    }

    private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
        // A stale cookie is cleared on the way out so the browser stops replaying a token
        // that will never be accepted again.
        if (SessionCookies.read(request) != null) {
            response.addHeader(HttpHeaders.SET_COOKIE, SessionCookies.clear(request).toString());
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), new ApiError(
                Instant.now(),
                HttpServletResponse.SC_UNAUTHORIZED,
                "AUTH_REQUIRED",
                "Sign in to use ArchMind",
                request.getRequestURI(),
                Map.of()));
    }
}
