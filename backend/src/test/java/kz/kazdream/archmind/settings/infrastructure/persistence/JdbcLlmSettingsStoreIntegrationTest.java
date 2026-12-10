package kz.kazdream.archmind.settings.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;
import kz.kazdream.archmind.settings.application.LlmSettingsCommand;
import kz.kazdream.archmind.settings.application.LlmSettingsException;
import kz.kazdream.archmind.settings.application.port.in.LlmSettingsUseCase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import kz.kazdream.archmind.support.TestPostgresContainerFactory;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "archmind.indexing.poll-interval=1h",
            "archmind.settings.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        })
@Testcontainers(disabledWithoutDocker = true)
class JdbcLlmSettingsStoreIntegrationTest {

    private static final String SECRET = "unmistakable-database-secret-407";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = TestPostgresContainerFactory.create();

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    LlmSettingsUseCase settings;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void clearSettings() {
        jdbc.sql("DELETE FROM llm_settings").update();
    }

    @Test
    void roundTripsEncryptedSettingsAndRejectsAStaleRevision() {
        var saved = settings.save(command(0));

        assertThat(saved.version()).isEqualTo(1);
        assertThat(saved.updatedAt()).isNotNull();
        assertThat(saved.configuredSecretKeys()).containsExactly("apiKey");
        assertThat(settings.view().updatedAt()).isEqualTo(saved.updatedAt());
        assertThat(settings.active()).hasValueSatisfying(active -> {
            assertThat(active.provider().id()).isEqualTo("openai");
            assertThat(active.secret("apiKey")).isEqualTo(SECRET);
        });

        String storedCiphertext = jdbc.sql(
                        "SELECT encrypted_secrets FROM llm_settings WHERE singleton_id = 1")
                .query(String.class)
                .single();
        assertThat(storedCiphertext).isNotBlank().doesNotContain(SECRET);
        assertThat(jdbc.sql("""
                                SELECT jsonb_exists(values_json, 'apiKey')
                                FROM llm_settings
                                WHERE singleton_id = 1
                                """)
                        .query(Boolean.class)
                        .single())
                .isFalse();

        assertThatThrownBy(() -> settings.save(command(0)))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> assertThat(((LlmSettingsException) error).code())
                        .isEqualTo("LLM_SETTINGS_CHANGED"));
    }

    private static LlmSettingsCommand command(long version) {
        return new LlmSettingsCommand(
                version,
                true,
                "openai",
                Map.of(
                        "baseUrl", "https://api.openai.com/v1",
                        "model", "gpt-test",
                        "externalDataSharingAccepted", true),
                Map.of("apiKey", SECRET),
                Set.of());
    }
}
