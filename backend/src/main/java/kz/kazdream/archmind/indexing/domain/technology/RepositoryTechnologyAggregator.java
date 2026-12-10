package kz.kazdream.archmind.indexing.domain.technology;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Reduces file-scoped detector observations to a small repository profile.
 *
 * <p>The core aggregation is technology agnostic: adapters supply categorized
 * names and weights, while this class applies deterministic dominance and
 * ambiguity rules. An exact tie is omitted instead of being guessed.
 */
public final class RepositoryTechnologyAggregator {

    public static final String PRIMARY_LANGUAGE = "PRIMARY_LANGUAGE";
    public static final String PRIMARY_FRAMEWORK = "PRIMARY_FRAMEWORK";
    public static final String FRAMEWORK_VERSION = "FRAMEWORK_VERSION";
    public static final String BUILD_TOOL = "BUILD_TOOL";
    private static final int MAX_EVIDENCE = 8;
    private static final double CONFIDENCE_EPSILON = 0.000_001;

    private RepositoryTechnologyAggregator() {}

    public static List<DetectedProperty> aggregate(List<Observation> observations) {
        List<Observation> safeObservations = List.copyOf(observations);
        List<DetectedProperty> properties = new ArrayList<>(4);

        dominant(safeObservations, TechnologyCategory.LANGUAGE)
                .map(group -> property(PRIMARY_LANGUAGE, group.name(), group.observations()))
                .ifPresent(properties::add);

        Optional<CandidateGroup> framework =
                dominant(safeObservations, TechnologyCategory.FRAMEWORK);
        framework.map(group -> property(
                        PRIMARY_FRAMEWORK, group.name(), group.observations()))
                .ifPresent(properties::add);
        framework.flatMap(RepositoryTechnologyAggregator::dominantVersion)
                .map(version -> property(
                        FRAMEWORK_VERSION, version.name(), version.observations()))
                .ifPresent(properties::add);

        dominant(safeObservations, TechnologyCategory.BUILD_TOOL)
                .map(group -> property(BUILD_TOOL, group.name(), group.observations()))
                .ifPresent(properties::add);

        return List.copyOf(properties);
    }

    private static Optional<CandidateGroup> dominant(
            List<Observation> observations, TechnologyCategory category) {
        Map<String, List<Observation>> grouped = new LinkedHashMap<>();
        observations.stream()
                .filter(observation -> observation.category() == category)
                .forEach(observation -> grouped
                        .computeIfAbsent(normalized(observation.name()), ignored -> new ArrayList<>())
                        .add(observation));
        return unambiguousWinner(grouped);
    }

    private static Optional<CandidateGroup> dominantVersion(CandidateGroup framework) {
        if (framework.observations().stream()
                .anyMatch(observation -> observation.version() == null)) {
            return Optional.empty();
        }
        Map<String, List<Observation>> versions = new LinkedHashMap<>();
        framework.observations().stream()
                .forEach(observation -> versions
                        .computeIfAbsent(normalized(observation.version()), ignored -> new ArrayList<>())
                        .add(observation.withName(observation.version())));
        return unambiguousWinner(versions);
    }

    private static Optional<CandidateGroup> unambiguousWinner(
            Map<String, List<Observation>> grouped) {
        List<CandidateGroup> candidates = grouped.values().stream()
                .map(CandidateGroup::new)
                .sorted(CandidateGroup.ORDER)
                .toList();
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        if (candidates.size() > 1 && candidates.get(0).tiedWith(candidates.get(1))) {
            return Optional.empty();
        }
        return Optional.of(candidates.get(0));
    }

    private static DetectedProperty property(
            String key, String value, List<Observation> observations) {
        long weight = observations.stream()
                .mapToLong(Observation::dominanceWeight)
                .reduce(RepositoryTechnologyAggregator::saturatedAdd)
                .orElseThrow();
        double weightedConfidence = observations.stream()
                .mapToDouble(observation ->
                        observation.confidence() * observation.dominanceWeight())
                .sum() / weight;
        List<Observation> evidence = observations.stream()
                .sorted(Observation.EVIDENCE_ORDER)
                .limit(MAX_EVIDENCE)
                .toList();
        return new DetectedProperty(
                key,
                value,
                Math.min(1, Math.max(0, weightedConfidence)),
                weight,
                observations.size(),
                evidence);
    }

    private static long saturatedAdd(long left, long right) {
        if (Long.MAX_VALUE - left < right) {
            return Long.MAX_VALUE;
        }
        return left + right;
    }

    private static String normalized(String value) {
        return value.strip().toLowerCase(Locale.ROOT);
    }

    public record Observation(
            UUID indexedFileId,
            UUID indexedCommitId,
            String commitSha,
            String path,
            TechnologyCategory category,
            String name,
            String version,
            double confidence,
            long dominanceWeight,
            Integer sourceLine,
            String detectorName,
            String detectorVersion) {

        private static final Comparator<Observation> EVIDENCE_ORDER =
                Comparator.comparingLong(Observation::dominanceWeight)
                        .reversed()
                        .thenComparing(
                                Comparator.comparingDouble(Observation::confidence).reversed())
                        .thenComparing(Observation::path)
                        .thenComparing(Observation::detectorName);

        public Observation {
            Objects.requireNonNull(indexedFileId, "indexedFileId");
            Objects.requireNonNull(indexedCommitId, "indexedCommitId");
            requireText(commitSha, "commitSha", 64);
            requireText(path, "path", 2_000);
            Objects.requireNonNull(category, "category");
            requireText(name, "name", 255);
            version = optionalText(version, "version", 120);
            if (!Double.isFinite(confidence) || confidence < 0 || confidence > 1) {
                throw new IllegalArgumentException("confidence must be between 0 and 1");
            }
            if (dominanceWeight <= 0) {
                throw new IllegalArgumentException("dominanceWeight must be positive");
            }
            if (sourceLine != null && sourceLine <= 0) {
                throw new IllegalArgumentException("sourceLine must be positive");
            }
            requireText(detectorName, "detectorName", 160);
            requireText(detectorVersion, "detectorVersion", 120);
        }

        private Observation withName(String replacementName) {
            return new Observation(
                    indexedFileId,
                    indexedCommitId,
                    commitSha,
                    path,
                    category,
                    replacementName,
                    null,
                    confidence,
                    dominanceWeight,
                    sourceLine,
                    detectorName,
                    detectorVersion);
        }
    }

    public record DetectedProperty(
            String key,
            String value,
            double confidence,
            long dominanceWeight,
            int supportingSignalCount,
            List<Observation> evidence) {

        public DetectedProperty {
            requireText(key, "key", 64);
            requireText(value, "value", 255);
            if (!Double.isFinite(confidence) || confidence < 0 || confidence > 1) {
                throw new IllegalArgumentException("confidence must be between 0 and 1");
            }
            if (dominanceWeight <= 0 || supportingSignalCount <= 0) {
                throw new IllegalArgumentException("detected-property support must be positive");
            }
            evidence = List.copyOf(evidence);
        }
    }

    private record CandidateGroup(
            String name,
            long weight,
            double confidence,
            List<Observation> observations) {

        private static final Comparator<CandidateGroup> ORDER =
                Comparator.comparingLong(CandidateGroup::weight)
                        .reversed()
                        .thenComparing(
                                Comparator.comparingDouble(CandidateGroup::confidence).reversed())
                        .thenComparing(group -> normalized(group.name()));

        private CandidateGroup(List<Observation> observations) {
            this(
                    observations.stream()
                            .map(Observation::name)
                            .min(String.CASE_INSENSITIVE_ORDER)
                            .orElseThrow(),
                    observations.stream()
                            .mapToLong(Observation::dominanceWeight)
                            .reduce(RepositoryTechnologyAggregator::saturatedAdd)
                            .orElseThrow(),
                    weightedConfidence(observations),
                    List.copyOf(observations));
        }

        private boolean tiedWith(CandidateGroup other) {
            return weight == other.weight
                    && Math.abs(confidence - other.confidence) < CONFIDENCE_EPSILON;
        }

        private static double weightedConfidence(List<Observation> observations) {
            long weight = observations.stream()
                    .mapToLong(Observation::dominanceWeight)
                    .reduce(RepositoryTechnologyAggregator::saturatedAdd)
                    .orElseThrow();
            return observations.stream()
                    .mapToDouble(observation ->
                            observation.confidence() * observation.dominanceWeight())
                    .sum() / weight;
        }
    }

    private static void requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(
                    field + " must contain between 1 and " + maxLength + " characters");
        }
    }

    private static String optionalText(String value, String field, int maxLength) {
        if (value == null) {
            return null;
        }
        requireText(value, field, maxLength);
        return value.strip();
    }
}
