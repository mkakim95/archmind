package kz.kazdream.archmind.analysis.support;

import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Serializes analyzer attributes into the JSON objects the knowledge store stores. */
public final class AnalysisJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AnalysisJson() {}

    public static String object(Map<String, ?> attributes) {
        try {
            return MAPPER.writeValueAsString(attributes);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("analysis attributes are not JSON serializable", exception);
        }
    }
}
