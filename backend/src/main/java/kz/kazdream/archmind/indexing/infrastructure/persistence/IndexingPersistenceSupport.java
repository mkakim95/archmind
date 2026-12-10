package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

final class IndexingPersistenceSupport {

    private IndexingPersistenceSupport() {}

    static OffsetDateTime databaseTime(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    static String json(ObjectMapper objectMapper, Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "technology detection is not JSON serializable", exception);
        }
    }
}
