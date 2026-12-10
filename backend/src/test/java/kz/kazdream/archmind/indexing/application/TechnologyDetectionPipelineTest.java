package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryTechnologyDetector;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCandidate;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCategory;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyDetectionSignal;
import org.junit.jupiter.api.Test;

class TechnologyDetectionPipelineTest {

    @Test
    void ordersApplicableDetectorsAndSignalsDeterministically() {
        List<String> calls = new ArrayList<>();
        StubDetector zeta = detector(
                "zeta-detector",
                "2",
                ignored -> true,
                TechnologyCategory.BUILD_TOOL,
                "Maven",
                calls);
        StubDetector alpha = detector(
                "alpha-detector",
                "1",
                ignored -> true,
                TechnologyCategory.LANGUAGE,
                "Java",
                calls);
        IndexingFileInput file = input("src/App.java", "class App {}");

        TechnologyDetectionPipeline pipeline =
                new TechnologyDetectionPipeline(List.of(zeta, alpha));
        FileTechnologyDetection detection = pipeline.detect(file);

        assertThat(calls).containsExactly("alpha-detector", "zeta-detector");
        assertThat(pipeline.detectorVersion(file))
                .isEqualTo("alpha-detector@1,zeta-detector@2");
        assertThat(detection.signals())
                .extracting(signal -> signal.candidate().name())
                .containsExactly("Java", "Maven");
        assertThat(new TechnologyDetectionPipeline(List.of(alpha, zeta)).detect(file))
                .isEqualTo(detection);
    }

    @Test
    void returnsEmptyUnsupportedResultsAndNeverOffersBinaryContentToDetectors() {
        CountingUnsupportedDetector detector = new CountingUnsupportedDetector();
        TechnologyDetectionPipeline pipeline =
                new TechnologyDetectionPipeline(List.of(detector));
        IndexingFileInput text = input("README.md", "plain text");
        IndexingFileInput binary = input("assets/data.bin", "prefix\0suffix");

        assertThat(pipeline.detect(text))
                .isEqualTo(FileTechnologyDetection.empty(text.path()));
        assertThat(pipeline.detectorVersion(text)).isEqualTo("unsupported");
        assertThat(pipeline.detect(binary))
                .isEqualTo(FileTechnologyDetection.empty(binary.path()));
        assertThat(pipeline.detectorVersion(binary)).isEqualTo("unsupported");
        assertThat(detector.supportCalls).isEqualTo(2);
    }

    @Test
    void hashesLongSignaturesIndependentlyOfRegistrationOrder() {
        String firstName = "a" + "x".repeat(70);
        String secondName = "b" + "y".repeat(70);
        StubDetector first = detector(
                firstName,
                "1.0.0",
                ignored -> true,
                TechnologyCategory.LANGUAGE,
                "Java",
                new ArrayList<>());
        StubDetector second = detector(
                secondName,
                "2.0.0",
                ignored -> true,
                TechnologyCategory.BUILD_TOOL,
                "Maven",
                new ArrayList<>());
        IndexingFileInput file = input("src/App.java", "class App {}");

        String left = new TechnologyDetectionPipeline(List.of(first, second))
                .detectorVersion(file);
        String right = new TechnologyDetectionPipeline(List.of(second, first))
                .detectorVersion(file);

        assertThat(left)
                .startsWith("technology-pipeline-sha256:")
                .isEqualTo(right);
    }

    private static StubDetector detector(
            String name,
            String version,
            Predicate<IndexingFileInput> supports,
            TechnologyCategory category,
            String candidateName,
            List<String> calls) {
        return new StubDetector(
                name,
                version,
                supports,
                new TechnologyCandidate(category, candidateName, null),
                calls);
    }

    private record StubDetector(
            String name,
            String version,
            Predicate<IndexingFileInput> supported,
            TechnologyCandidate candidate,
            List<String> calls) implements RepositoryTechnologyDetector {

        @Override
        public boolean supports(IndexingFileInput file) {
            return supported.test(file);
        }

        @Override
        public FileTechnologyDetection detect(IndexingFileInput file) {
            calls.add(name);
            return new FileTechnologyDetection(
                    file.path(),
                    List.of(new TechnologyDetectionSignal(
                            candidate, 1, 1, null, name, version)));
        }
    }

    private static final class CountingUnsupportedDetector
            implements RepositoryTechnologyDetector {

        private int supportCalls;

        @Override
        public String name() {
            return "unsupported-fixture";
        }

        @Override
        public String version() {
            return "1";
        }

        @Override
        public boolean supports(IndexingFileInput file) {
            supportCalls++;
            return false;
        }

        @Override
        public FileTechnologyDetection detect(IndexingFileInput file) {
            throw new AssertionError("unsupported detector must not run");
        }
    }

    private static IndexingFileInput input(String path, String content) {
        return new IndexingFileInput(
                UUID.fromString("10000000-0000-0000-0000-000000000001"),
                UUID.fromString("20000000-0000-0000-0000-000000000001"),
                "main",
                path,
                "a".repeat(40),
                content);
    }
}
