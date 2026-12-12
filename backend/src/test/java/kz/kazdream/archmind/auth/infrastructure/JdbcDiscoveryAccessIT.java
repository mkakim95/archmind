package kz.kazdream.archmind.auth.infrastructure;

import static org.assertj.core.api.Assertions.*;

import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.auth.AuthProperties;
import kz.kazdream.archmind.auth.application.AuthenticationException;
import kz.kazdream.archmind.auth.application.DiscoveryAccess;
import kz.kazdream.archmind.auth.domain.AuthSession;
import kz.kazdream.archmind.auth.infrastructure.web.AuthenticationFilter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class JdbcDiscoveryAccessIT {
    @Test
    void discoveryRequiresAnExplicitLiveGrantAndSameOriginWriteHeader() {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        Flyway.configure().dataSource(db).load().migrate();
        var jdbc = new JdbcTemplate(db);
        UUID id = UUID.randomUUID();
        String subject = "operator-" + id;
        var access = new DiscoveryAccess(jdbc, new AuthProperties(true, subject, "custom", null, 0, null), true);
        var request = new MockHttpServletRequest("POST", "/api/discovery/subscriptions");
        var session = new AuthSession("test", subject, Instant.now(), Instant.now().plusSeconds(60));
        request.setAttribute(AuthenticationFilter.SESSION_ATTRIBUTE, session);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            jdbc.update("INSERT INTO access_principal VALUES (?, 'local', ?, true)", id, subject);
            assertThat(access.canDiscover(session)).isFalse();
            jdbc.update("INSERT INTO administrator_grant VALUES (?)", id);
            assertThat(access.canDiscover(session)).isTrue();
            assertThatThrownBy(() -> access.requireAdmin("SUBSCRIBE", null)).isInstanceOf(AuthenticationException.class);
            request.addHeader("X-ArchMind-Discovery", "1");
            assertThat(access.requireAdmin("SUBSCRIBE", null)).isEqualTo(id);
            jdbc.update("DELETE FROM administrator_grant WHERE principal_id=?", id);
            assertThatThrownBy(() -> access.requireAdmin("SUBSCRIBE", null)).isInstanceOf(AuthenticationException.class);
            assertThat(jdbc.queryForList("SELECT allowed FROM audit_event WHERE principal_id=? ORDER BY id",
                    Boolean.class, id)).containsExactly(false, true, false);
        } finally {
            RequestContextHolder.resetRequestAttributes();
            jdbc.update("DELETE FROM audit_event WHERE principal_id=?", id);
            jdbc.update("DELETE FROM access_principal WHERE id=?", id);
        }
    }
}
