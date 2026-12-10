package kz.kazdream.archmind.analysis.java;

import java.util.Map;

record JavaRestExtractionInput(
        JavaAstExtractionContext ast,
        Map<String, String> constants) {

    JavaRestExtractionInput {
        constants = Map.copyOf(constants);
    }
}
