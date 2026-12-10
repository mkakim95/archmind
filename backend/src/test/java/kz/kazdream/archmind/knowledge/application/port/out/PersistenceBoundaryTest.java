package kz.kazdream.archmind.knowledge.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.List;
import org.junit.jupiter.api.Test;

class PersistenceBoundaryTest {

    @Test
    void repositoryPortsDoNotExposePersistenceFrameworkTypes() {
        List<Class<?>> ports = List.of(
                ArchitectureKnowledgeRepository.class,
                ChunkRepository.class,
                FileKnowledgeRepository.class);

        for (Class<?> port : ports) {
            for (Method method : port.getDeclaredMethods()) {
                assertDomainType(method.getGenericReturnType(), port, method);
                for (Type parameter : method.getGenericParameterTypes()) {
                    assertDomainType(parameter, port, method);
                }
            }
        }
    }

    private static void assertDomainType(Type type, Class<?> port, Method method) {
        String name = type.getTypeName();
        assertThat(name)
                .as("%s#%s must not expose a persistence type", port.getSimpleName(), method.getName())
                .doesNotContain(".infrastructure.")
                .doesNotContain("org.springframework.jdbc")
                .doesNotContain("jakarta.persistence");
    }
}
