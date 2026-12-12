package kz.kazdream.archmind.environment.infrastructure;

import static org.assertj.core.api.Assertions.*;

import kz.kazdream.archmind.environment.infrastructure.web.EnvironmentScopeGuard;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

class EnvironmentScopeGuardTest {
    private final EnvironmentScopeGuard guard = new EnvironmentScopeGuard();

    @Test void defaultControllersNeverIgnoreAnEnvironmentSelection() {
        var request = new MockHttpServletRequest("GET", "/api/facts");
        assertThat(guard.preHandle(request, null, this)).isTrue();
        request.addParameter("environment", "stage");
        assertThatThrownBy(() -> guard.preHandle(request, null, this)).isInstanceOf(ResponseStatusException.class);
        request.addParameter("revision", "abc");
        assertThatThrownBy(() -> guard.preHandle(request, null, this)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void scopedGraphAndExistingImpactPathsAcceptOneRevision() {
        for (String path : new String[]{"/api/environments/stage/graph", "/api/impact/resources/a/services/b/paths"}) {
            var request = new MockHttpServletRequest("GET", path);
            request.addParameter("revision", "abc");
            assertThat(guard.preHandle(request, null, this)).isTrue();
            request.addParameter("revision", "def");
            assertThatThrownBy(() -> guard.preHandle(request, null, this)).isInstanceOf(ResponseStatusException.class);
        }
    }
}
