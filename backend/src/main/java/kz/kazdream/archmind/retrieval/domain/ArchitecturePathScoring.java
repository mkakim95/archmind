package kz.kazdream.archmind.retrieval.domain;

public final class ArchitecturePathScoring {

    private ArchitecturePathScoring() {}

    public static double score(double minimumInteractionConfidence, int steps, boolean exactSeed) {
        if (minimumInteractionConfidence < 0 || minimumInteractionConfidence > 1 || steps < 1) {
            throw new IllegalArgumentException("path score input is invalid");
        }
        return Math.min(
                1.0,
                minimumInteractionConfidence * Math.pow(0.9, steps - 1)
                        + (exactSeed ? 0.05 : 0.0));
    }
}
