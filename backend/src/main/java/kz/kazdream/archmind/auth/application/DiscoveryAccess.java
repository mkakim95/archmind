package kz.kazdream.archmind.auth.application;

import java.util.UUID;
import kz.kazdream.archmind.auth.AuthProperties;
import kz.kazdream.archmind.auth.domain.AuthSession;
import kz.kazdream.archmind.auth.infrastructure.web.AuthenticationFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Discovery is opt-in even for the explicitly configured local operator. */
@Service
public class DiscoveryAccess {
    private final JdbcTemplate jdbc;
    private final AuthProperties auth;
    private final boolean enabled;

    public DiscoveryAccess(JdbcTemplate jdbc, AuthProperties auth,
            @Value("${archmind.discovery.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.auth = auth;
        this.enabled = enabled;
    }

    private boolean configured() {
        return enabled && auth.enabled() && !auth.usesDefaultCredentials();
    }

    public boolean isAdmin(UUID principal) {
        return configured() && principal != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM access_principal p JOIN administrator_grant a ON a.principal_id=p.id
                    WHERE p.id=? AND p.enabled AND p.issuer='local' AND p.subject=?)
                """, Boolean.class, principal, auth.username()));
    }

    private UUID resolve(AuthSession session) {
        if (!configured() || session == null || !auth.username().equals(session.username())) return null;
        return jdbc.queryForList("SELECT id FROM access_principal WHERE issuer='local' AND subject=?",
                UUID.class, session.username()).stream().findFirst().orElse(null);
    }

    public boolean canDiscover(AuthSession session) {
        return isAdmin(resolve(session));
    }

    public UUID requireAdmin(String action, UUID resource) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)
                || !(attributes.getRequest().getAttribute(AuthenticationFilter.SESSION_ATTRIBUTE)
                    instanceof AuthSession session)) {
            throw new AuthenticationException("AUTH_REQUIRED", 401, "Sign in required");
        }
        var request = attributes.getRequest();
        UUID principal = resolve(session);
        boolean allowed = isAdmin(principal) && ("GET".equals(request.getMethod())
                || "1".equals(request.getHeader("X-ArchMind-Discovery"))
                && !"cross-site".equals(request.getHeader("Sec-Fetch-Site")));
        jdbc.update("INSERT INTO audit_event(principal_id, action, resource_id, allowed) VALUES (?,?,?,?)",
                principal, action, resource, allowed);
        if (!allowed) throw new AuthenticationException("FORBIDDEN", 403, "Administrator access required");
        return principal;
    }

    public int inheritedAccess(UUID group) {
        if (group == null) return 0;
        return jdbc.queryForObject("""
                SELECT count(DISTINCT g.principal_id) FROM group_grant g
                JOIN access_principal p ON p.id=g.principal_id AND p.enabled
                JOIN service_group ancestor ON ancestor.id=g.group_id
                JOIN service_group target ON target.id=?
                WHERE target.path=ancestor.path OR starts_with(target.path,ancestor.path || '/')
                """, Integer.class, group);
    }
}
