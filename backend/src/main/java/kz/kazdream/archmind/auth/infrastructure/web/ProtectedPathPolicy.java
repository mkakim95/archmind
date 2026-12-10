package kz.kazdream.archmind.auth.infrastructure.web;

/**
 * Decides which request paths require a session. The rule is default-deny for
 * everything the application exposes as an interface for machines: a controller
 * added tomorrow is protected without anyone remembering to list it here, and
 * only the paths below opt out.
 *
 * <p>Paths are matched generically, never against a provider, repository, or
 * business name. Webhook endpoints are recognized by their shape
 * ({@code /api/<provider>/webhooks/...}) so a new source adapter inherits the
 * exemption together with its own signature verification, exactly as the
 * existing ones do.
 */
final class ProtectedPathPolicy {

    private static final String API_PREFIX = "/api/";

    private static final String ACTUATOR_PREFIX = "/actuator";

    /** Sign-in itself, and a sign-out that must work even once a session has lapsed. */
    private static final String LOGIN_PATH = "/api/auth/login";

    private static final String LOGOUT_PATH = "/api/auth/logout";

    /** Container probes run before anyone can sign in and must not depend on a session. */
    private static final String HEALTH_PATH = "/actuator/health";

    private ProtectedPathPolicy() {}

    static boolean requiresSession(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        if (suspicious(path)) {
            // A path the container did not fully normalize is never argued into an exemption.
            return true;
        }
        if (!(path.startsWith(API_PREFIX) || path.equals(ACTUATOR_PREFIX) || path.startsWith(ACTUATOR_PREFIX + "/"))) {
            // Static assets and the interface shell itself: the sign-in page has to load.
            return false;
        }
        if (path.equals(LOGIN_PATH) || path.equals(LOGOUT_PATH)) {
            return false;
        }
        if (path.equals(HEALTH_PATH) || path.startsWith(HEALTH_PATH + "/")) {
            return false;
        }
        return !isWebhook(path);
    }

    /** True for {@code /api/<provider>/webhooks/...}, whichever provider that is. */
    private static boolean isWebhook(String path) {
        String[] segments = path.split("/", -1);
        return segments.length > 4 && "api".equals(segments[1]) && "webhooks".equals(segments[3]);
    }

    private static boolean suspicious(String path) {
        return path.contains("..") || path.contains("//") || path.indexOf('\\') >= 0;
    }
}
