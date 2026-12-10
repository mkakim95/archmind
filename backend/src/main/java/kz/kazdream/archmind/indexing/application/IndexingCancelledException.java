package kz.kazdream.archmind.indexing.application;

/**
 * Ends a run an operator asked to stop.
 *
 * <p>It travels the same path as an indexing failure so the worker unwinds the run in one place,
 * but it is not one: the file it surfaces on is not at fault, and single-file isolation must let it
 * through instead of counting it as a lost file.
 */
public class IndexingCancelledException extends RuntimeException {

    public IndexingCancelledException(String message) {
        super(message);
    }
}
