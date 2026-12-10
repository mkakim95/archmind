package kz.kazdream.archmind.indexing.domain.technology;

/**
 * Generic kinds of repository technology that detector adapters may report.
 *
 * <p>Framework versions belong to the {@link #FRAMEWORK} candidate so the
 * knowledge model does not need a framework-specific version category.
 */
public enum TechnologyCategory {
    LANGUAGE,
    FRAMEWORK,
    BUILD_TOOL
}
