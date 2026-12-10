package kz.kazdream.archmind.settings.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import kz.kazdream.archmind.settings.application.LlmSettingsException;
import kz.kazdream.archmind.settings.application.port.out.LlmSettingsStore;
import kz.kazdream.archmind.settings.application.port.out.StoredLlmSettings;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcLlmSettingsStore implements LlmSettingsStore {

    private static final String SELECT_COLUMNS = """
            provider_id, enabled, values_json::text AS values_json,
            encrypted_secrets, secret_keys_json::text AS secret_keys_json,
            version, updated_at
            """;

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public JdbcLlmSettingsStore(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<StoredLlmSettings> load() {
        return jdbc.sql("SELECT " + SELECT_COLUMNS + " FROM llm_settings WHERE singleton_id = 1")
                .query(this::map)
                .optional();
    }

    @Override
    @Transactional
    public StoredLlmSettings save(StoredLlmSettings settings, long expectedVersion) {
        Optional<StoredLlmSettings> saved = expectedVersion == 0
                ? insert(settings)
                : update(settings, expectedVersion);
        return saved.orElseThrow(() -> new LlmSettingsException(
                "LLM_SETTINGS_CHANGED",
                409,
                "The LLM settings changed in another session; reload before saving"));
    }

    private Optional<StoredLlmSettings> insert(StoredLlmSettings settings) {
        return jdbc.sql("""
                        INSERT INTO llm_settings (
                            singleton_id, provider_id, enabled, values_json,
                            encrypted_secrets, secret_keys_json, version, updated_at
                        )
                        VALUES (
                            1, :providerId, :enabled, CAST(:valuesJson AS jsonb),
                            :encryptedSecrets, CAST(:secretKeysJson AS jsonb), 1, :updatedAt
                        )
                        ON CONFLICT (singleton_id) DO NOTHING
                        RETURNING
                        """ + SELECT_COLUMNS)
                .param("providerId", settings.providerId())
                .param("enabled", settings.enabled())
                .param("valuesJson", json(settings.values()))
                .param("encryptedSecrets", settings.encryptedSecrets(), Types.VARCHAR)
                .param("secretKeysJson", json(settings.secretKeys()))
                .param("updatedAt", databaseTime(settings.updatedAt()))
                .query(this::map)
                .optional();
    }

    private Optional<StoredLlmSettings> update(StoredLlmSettings settings, long expectedVersion) {
        return jdbc.sql("""
                        UPDATE llm_settings
                        SET provider_id = :providerId,
                            enabled = :enabled,
                            values_json = CAST(:valuesJson AS jsonb),
                            encrypted_secrets = :encryptedSecrets,
                            secret_keys_json = CAST(:secretKeysJson AS jsonb),
                            version = version + 1,
                            updated_at = :updatedAt
                        WHERE singleton_id = 1
                          AND version = :expectedVersion
                        RETURNING
                        """ + SELECT_COLUMNS)
                .param("providerId", settings.providerId())
                .param("enabled", settings.enabled())
                .param("valuesJson", json(settings.values()))
                .param("encryptedSecrets", settings.encryptedSecrets(), Types.VARCHAR)
                .param("secretKeysJson", json(settings.secretKeys()))
                .param("updatedAt", databaseTime(settings.updatedAt()))
                .param("expectedVersion", expectedVersion)
                .query(this::map)
                .optional();
    }

    private StoredLlmSettings map(ResultSet row, int rowNumber) throws SQLException {
        try {
            Map<String, Object> values = objectMapper.readValue(
                    row.getString("values_json"),
                    new TypeReference<Map<String, Object>>() {});
            Set<String> secretKeys = new LinkedHashSet<>(objectMapper.readValue(
                    row.getString("secret_keys_json"),
                    new TypeReference<java.util.List<String>>() {}));
            return new StoredLlmSettings(
                    row.getString("provider_id"),
                    row.getBoolean("enabled"),
                    values,
                    row.getString("encrypted_secrets"),
                    secretKeys,
                    row.getLong("version"),
                    row.getObject("updated_at", OffsetDateTime.class).toInstant());
        } catch (JacksonException exception) {
            throw new SQLException("stored LLM settings contain invalid JSON", exception);
        }
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("LLM settings are not JSON serializable", exception);
        }
    }

    private static OffsetDateTime databaseTime(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }
}
