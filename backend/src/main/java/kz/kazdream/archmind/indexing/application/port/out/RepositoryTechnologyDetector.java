package kz.kazdream.archmind.indexing.application.port.out;

import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;

/**
 * Extension contract for inert, file-level repository technology detection.
 *
 * <p>Adapters inspect only the supplied immutable repository content. They
 * must not execute repository code, builds, plugins, or dependency resolution.
 */
public interface RepositoryTechnologyDetector {

    String name();

    String version();

    boolean supports(IndexingFileInput file);

    FileTechnologyDetection detect(IndexingFileInput file);
}
