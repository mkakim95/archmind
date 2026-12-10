package kz.kazdream.archmind.indexing.domain.technology;

import java.util.ArrayList;
import java.util.List;

/**
 * Immutable technology observations produced for one repository-relative file.
 */
public record FileTechnologyDetection(
        String path,
        List<TechnologyDetectionSignal> signals) {

    public FileTechnologyDetection {
        path = TechnologyValues.repositoryPath(path);
        if (path.startsWith("/")
                || path.matches("(^|.*/)\\.\\.(/.*|$)")) {
            throw new IllegalArgumentException("path must be repository-relative");
        }
        if (signals == null) {
            throw new IllegalArgumentException("signals must not be null");
        }
        if (signals.size() > TechnologyValues.MAX_SIGNALS_PER_FILE) {
            throw new IllegalArgumentException(
                    "signals must not contain more than "
                            + TechnologyValues.MAX_SIGNALS_PER_FILE + " entries");
        }
        signals = List.copyOf(signals);
        if (signals.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("signals must not contain null entries");
        }
    }

    public static FileTechnologyDetection empty(String path) {
        return new FileTechnologyDetection(path, List.of());
    }

    public static FileTechnologyDetection merge(
            String path,
            List<FileTechnologyDetection> detections) {
        if (detections == null) {
            throw new IllegalArgumentException("detections must not be null");
        }
        List<TechnologyDetectionSignal> merged = new ArrayList<>();
        for (FileTechnologyDetection detection : detections) {
            if (detection == null) {
                throw new IllegalArgumentException("detections must not contain null entries");
            }
            if (!path.equals(detection.path())) {
                throw new IllegalArgumentException("all detections must belong to " + path);
            }
            merged.addAll(detection.signals());
        }
        return new FileTechnologyDetection(path, merged);
    }
}
