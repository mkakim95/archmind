package kz.kazdream.archmind.chat.application;

/**
 * Strict provider schema for grounded claims. All object properties are
 * required for strict-schema APIs; the relation itself is explicitly nullable
 * because most architecture explanations are evidence-backed facts rather
 * than stored relations.
 */
public final class GroundedModelJsonSchema {

    private static final String SCHEMA = """
            {
              "type": "object",
              "additionalProperties": false,
              "properties": {
                "claims": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "additionalProperties": false,
                    "properties": {
                      "text": {"type": "string"},
                      "evidenceIds": {
                        "type": "array",
                        "items": {"type": "string"}
                      },
                      "relation": {
                        "anyOf": [
                          {
                            "type": "object",
                            "additionalProperties": false,
                            "properties": {
                              "relationId": {"type": "string"},
                              "type": {"type": "string"},
                              "source": {"type": "string"},
                              "target": {"type": "string"}
                            },
                            "required": ["relationId", "type", "source", "target"]
                          },
                          {"type": "null"}
                        ]
                      },
                      "pathId": {
                        "anyOf": [
                          {"type": "string"},
                          {"type": "null"}
                        ]
                      }
                    },
                    "required": ["text", "evidenceIds", "relation", "pathId"]
                  }
                }
              },
              "required": ["claims"]
            }
            """;

    private GroundedModelJsonSchema() {}

    public static String schema() {
        return SCHEMA;
    }
}
