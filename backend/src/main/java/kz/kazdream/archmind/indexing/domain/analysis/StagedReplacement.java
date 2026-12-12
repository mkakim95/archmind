package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCategory;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyDetectionSignal;

/** The replay boundary deliberately has no reference to provider content. */
public record StagedReplacement(int version, Metadata file, String parserVersion, String contextSignature,
                                FileAnalysisResult analysis, FileTechnologyDetection technologies) {
    public StagedReplacement {
        if (version != 1) {
            throw new IllegalArgumentException("unsupported staged analysis version");
        }
        Objects.requireNonNull(analysis);
        Objects.requireNonNull(parserVersion);
        if (!file.path().equals(technologies.path())) {
            throw new IllegalArgumentException("technology detection belongs to a different path");
        }
    }

    public static StagedReplacement of(IndexingFileInput input, String parserVersion,
                                       FileAnalysisResult analysis, FileTechnologyDetection technologies) {
        return of(input, parserVersion, analysis, technologies, "unverified");
    }

    public static StagedReplacement of(IndexingFileInput input, String parserVersion,
                                       FileAnalysisResult analysis, FileTechnologyDetection technologies,
                                       String contextSignature) {
        String language = technologies.signals().stream()
                .filter(signal -> signal.candidate().category() == TechnologyCategory.LANGUAGE)
                .sorted(Comparator.comparingLong(TechnologyDetectionSignal::dominanceWeight)
                        .reversed().thenComparing(signal -> signal.candidate().name()))
                .map(signal -> signal.candidate().name()).findFirst().orElse(null);
        var file = new Metadata(input.serviceId(), input.repositoryId(), input.branch(), input.path(),
                input.commitSha(), input.contentHash(), input.byteSize(), language);
        return new StagedReplacement(1, file, parserVersion, contextSignature, analysis, technologies);
    }

    public record Metadata(UUID serviceId, UUID repositoryId, String branch, String path, String commitSha,
                           String contentHash, int byteSize, String language) {}
}
