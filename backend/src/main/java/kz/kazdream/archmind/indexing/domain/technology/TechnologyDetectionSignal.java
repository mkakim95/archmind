package kz.kazdream.archmind.indexing.domain.technology;

import java.util.Objects;

/**
 * Detector-attributed evidence for a technology candidate in one repository
 * file.
 */
public record TechnologyDetectionSignal(
        TechnologyCandidate candidate,
        double confidence,
        long dominanceWeight,
        Integer sourceLine,
        String detectorName,
        String detectorVersion) {

    public TechnologyDetectionSignal {
        Objects.requireNonNull(candidate, "candidate");
        if (!Double.isFinite(confidence) || confidence < 0.0 || confidence > 1.0) {
            throw new IllegalArgumentException("confidence must be finite and between 0 and 1");
        }
        if (dominanceWeight < 1 || dominanceWeight > TechnologyValues.MAX_DOMINANCE_WEIGHT) {
            throw new IllegalArgumentException(
                    "dominanceWeight must be between 1 and "
                            + TechnologyValues.MAX_DOMINANCE_WEIGHT);
        }
        if (sourceLine != null && sourceLine < 1) {
            throw new IllegalArgumentException("sourceLine must be positive when present");
        }
        detectorName = TechnologyValues.requiredText(
                detectorName, "detectorName", TechnologyValues.MAX_DETECTOR_NAME_LENGTH);
        detectorVersion = TechnologyValues.requiredText(
                detectorVersion, "detectorVersion", TechnologyValues.MAX_VERSION_LENGTH);
    }
}
