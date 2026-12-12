package kz.kazdream.archmind.auth.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.UUID;
import kz.kazdream.archmind.auth.AuthProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class DiscoveryAccessTest {
    @Test
    void disabledAuthenticationDefaultCredentialsAndMissingSessionNeverGrantAccess() {
        var jdbc = mock(JdbcTemplate.class);
        for (var properties : new AuthProperties[] {
                new AuthProperties(false, "operator", "custom", null, 0, null),
                new AuthProperties(true, "admin", "123", null, 0, null)}) {
            var access = new DiscoveryAccess(jdbc, properties, true);
            assertThat(access.isAdmin(UUID.randomUUID())).isFalse();
            assertThatThrownBy(() -> access.requireAdmin("SCAN", null))
                    .isInstanceOf(AuthenticationException.class);
        }
        verifyNoInteractions(jdbc);
    }
}
