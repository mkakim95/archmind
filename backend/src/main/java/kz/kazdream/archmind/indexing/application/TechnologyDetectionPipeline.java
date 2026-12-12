package kz.kazdream.archmind.indexing.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryTechnologyDetector;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyDetectionSignal;
import org.springframework.stereotype.Service;

/**
 * Deterministically selects and combines technology detector adapters.
 */
@Service
public final class TechnologyDetectionPipeline {

    private static final int MAX_INLINE_SIGNATURE_LENGTH = 120;
    private static final Pattern DESCRIPTOR =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]{0,119}");
    private static final Comparator<TechnologyDetectionSignal> SIGNAL_ORDER =
            Comparator.comparing((TechnologyDetectionSignal signal) -> signal.candidate().category())
                    .thenComparing(signal -> signal.candidate().name())
                    .thenComparing(
                            signal -> signal.candidate().version(),
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(TechnologyDetectionSignal::detectorName)
                    .thenComparing(TechnologyDetectionSignal::detectorVersion)
                    .thenComparing(
                            TechnologyDetectionSignal::sourceLine,
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparingDouble(TechnologyDetectionSignal::confidence)
                    .thenComparingLong(TechnologyDetectionSignal::dominanceWeight);

    private final List<DetectorBinding> detectors;

    public TechnologyDetectionPipeline(List<RepositoryTechnologyDetector> detectors) {
        Objects.requireNonNull(detectors, "detectors");
        List<DetectorBinding> bindings = new ArrayList<>(detectors.size());
        Set<String> identities = new HashSet<>();
        for (RepositoryTechnologyDetector detector : detectors) {
            Objects.requireNonNull(detector, "detectors must not contain null entries");
            String name = descriptor(detector.name(), "detector name");
            String version = descriptor(detector.version(), "detector version");
            String identity = name + "@" + version;
            if (!identities.add(identity)) {
                throw new IllegalArgumentException("duplicate technology detector " + identity);
            }
            bindings.add(new DetectorBinding(detector, name, version));
        }
        this.detectors = bindings.stream()
                .sorted(Comparator.comparing(DetectorBinding::name)
                        .thenComparing(DetectorBinding::version))
                .toList();
    }

    public String contextSignature() {
        return AnalyzerPipeline.sha256(detectors.stream()
                .map(detector -> detector.name() + "@" + detector.version())
                .collect(java.util.stream.Collectors.joining(",")));
    }

    public FileTechnologyDetection detect(IndexingFileInput file) {
        Objects.requireNonNull(file, "file");
        List<DetectorBinding> selected = selected(file);
        if (selected.isEmpty()) {
            return FileTechnologyDetection.empty(file.path());
        }
        List<TechnologyDetectionSignal> signals = new ArrayList<>();
        for (DetectorBinding binding : selected) {
            FileTechnologyDetection detection =
                    Objects.requireNonNull(binding.detector().detect(file), "detector result");
            if (!file.path().equals(detection.path())) {
                throw new IllegalStateException(
                        binding.name() + " returned technology detection for a different path");
            }
            for (TechnologyDetectionSignal signal : detection.signals()) {
                if (!binding.name().equals(signal.detectorName())
                        || !binding.version().equals(signal.detectorVersion())) {
                    throw new IllegalStateException(
                            binding.name() + " returned a signal with mismatched detector provenance");
                }
                signals.add(signal);
            }
        }
        signals.sort(SIGNAL_ORDER);
        return new FileTechnologyDetection(file.path(), signals);
    }

    /**
     * Stable signature of every detector applicable to this file.
     */
    public String detectorVersion(IndexingFileInput file) {
        Objects.requireNonNull(file, "file");
        List<DetectorBinding> selected = selected(file);
        if (selected.isEmpty()) {
            return "unsupported";
        }
        String signature = selected.stream()
                .map(binding -> binding.name() + "@" + binding.version())
                .reduce((left, right) -> left + "," + right)
                .orElseThrow();
        return signature.length() <= MAX_INLINE_SIGNATURE_LENGTH
                ? signature
                : "technology-pipeline-sha256:" + AnalyzerPipeline.sha256(signature);
    }

    private List<DetectorBinding> selected(IndexingFileInput file) {
        if (file.isBinary()) {
            return List.of();
        }
        return detectors.stream()
                .filter(binding -> binding.detector().supports(file))
                .toList();
    }

    private static String descriptor(String value, String field) {
        if (value == null || !DESCRIPTOR.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    field + " must be a safe identifier of at most 120 characters");
        }
        return value;
    }

    private record DetectorBinding(
            RepositoryTechnologyDetector detector,
            String name,
            String version) {}
}
