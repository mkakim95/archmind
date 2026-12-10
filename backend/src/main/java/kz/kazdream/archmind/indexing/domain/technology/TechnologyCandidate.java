package kz.kazdream.archmind.indexing.domain.technology;

import java.util.Objects;

/**
 * A technology value reported by a detector.
 *
 * @param category generic technology category
 * @param name display name, such as {@code Java} or {@code Spring Boot}
 * @param version exact version when safely determinable; otherwise {@code null}
 */
public record TechnologyCandidate(
        TechnologyCategory category,
        String name,
        String version) {

    public TechnologyCandidate {
        Objects.requireNonNull(category, "category");
        name = TechnologyValues.requiredText(
                name, "name", TechnologyValues.MAX_CANDIDATE_NAME_LENGTH);
        version = TechnologyValues.optionalText(
                version, "version", TechnologyValues.MAX_VERSION_LENGTH);
        if (category != TechnologyCategory.FRAMEWORK && version != null) {
            throw new IllegalArgumentException("only framework candidates may carry a version");
        }
    }
}
