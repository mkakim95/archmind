package kz.kazdream.archmind.servicecatalog.application.port.in;

/** Whether an indexing status transition was allowed to advance the catalog frontier. */
public enum CatalogFrontierUpdateOutcome {
    APPLIED_TO_FRONTIER,
    IGNORED_AS_STALE
}
