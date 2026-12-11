package kz.kazdream.archmind.indexing.application;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceRepositorySnapshot;

/**
 * Streams the files of a repository snapshot, keeping a bounded amount of what was already read.
 *
 * <p>A full index walks the snapshot twice: once to collect repository-wide analysis context and
 * once to analyze and store every file. Holding the repository between the two passes is what the
 * heap cannot afford, and reading every context file from the provider twice is what a provider
 * rate limit cannot afford. The context pass therefore retains what it reads while a budget lasts,
 * and the analysis pass consumes each retained file exactly once, which releases the budget again
 * as it advances. A repository too large for the budget stays correct and simply reads the
 * remainder a second time.
 *
 * <p>The listing is filtered once on construction, so a path excluded from indexing is invisible to
 * both passes and is never fetched from the provider.
 */
final class SnapshotFileReader {

    private final SourceRepositorySnapshot snapshot;
    private final List<String> paths;
    private final Map<String, String> retained = new HashMap<>();
    private long budget;

    /**
     * @param indexable applied to the file listing before anything is read, so a path this rejects
     *     is never fetched from the provider by either pass
     */
    SnapshotFileReader(
            SourceRepositorySnapshot snapshot, long retainedCharacters, Predicate<String> indexable) {
        this.snapshot = snapshot;
        this.paths = snapshot.paths().stream().filter(indexable).toList();
        this.budget = Math.max(0, retainedCharacters);
    }

    SourceCommit targetCommit() {
        return snapshot.targetCommit();
    }

    /** The paths of the pinned commit this job indexes, excluded ones already removed. */
    List<String> paths() {
        return paths;
    }

    /** How many paths of the pinned commit are excluded from indexing. */
    int excludedPathCount() {
        return snapshot.paths().size() - paths.size();
    }

    void readContextFiles(
            List<String> paths,
            int prefetchWindow,
            BiConsumer<String, String> consumer) {
        readPrefetched(paths, prefetchWindow, snapshot::content, (path, content) -> {
            retain(path, content);
            consumer.accept(path, content);
        });
    }

    void readFiles(List<String> paths, int prefetchWindow, BiConsumer<String, String> consumer) {
        readPrefetched(paths, prefetchWindow, this::content, consumer);
    }

    private void retain(String path, String content) {
        if (content.length() <= budget) {
            retained.put(path, content);
            budget -= content.length();
        }
    }

    /** Reads a file for the analysis pass, consuming the retained copy when there is one. */
    String content(String path) {
        synchronized (this) {
            String content = retained.remove(path);
            if (content != null) {
                budget += content.length();
                return content;
            }
        }
        return snapshot.content(path);
    }

    private static void readPrefetched(
            List<String> paths,
            int prefetchWindow,
            Function<String, String> reader,
            BiConsumer<String, String> consumer) {
        if (paths.isEmpty()) {
            return;
        }
        if (prefetchWindow <= 1) {
            paths.forEach(path -> consumer.accept(path, reader.apply(path)));
            return;
        }

        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        ArrayDeque<PendingContent> pending = new ArrayDeque<>(prefetchWindow);
        Iterator<String> remaining = paths.iterator();
        try {
            while (remaining.hasNext() && pending.size() < prefetchWindow) {
                pending.add(submit(executor, remaining.next(), reader));
            }
            while (!pending.isEmpty()) {
                PendingContent next = pending.remove();
                consumer.accept(next.path(), await(next));
                if (remaining.hasNext()) {
                    pending.add(submit(executor, remaining.next(), reader));
                }
            }
        } finally {
            pending.forEach(content -> content.future().cancel(true));
            executor.shutdownNow();
        }
    }

    private static PendingContent submit(
            ExecutorService executor, String path, Function<String, String> reader) {
        return new PendingContent(path, executor.submit(() -> reader.apply(path)));
    }

    private static String await(PendingContent content) {
        try {
            return content.future().get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new RetryableIndexingException(
                    "snapshot prefetch was interrupted for " + content.path(), exception);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new RetryableIndexingException(
                    "snapshot prefetch failed for " + content.path(), cause);
        }
    }

    private record PendingContent(String path, Future<String> future) {}
}
