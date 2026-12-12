package kz.kazdream.archmind.source.infrastructure;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Process-local limits shared by all clients of a configured API origin. */
@Component
public final class ProviderRequestBudget {
    private final ConcurrentHashMap<Origin, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int concurrency;
    private final int requestsPerSecond;
    private final long waitNanos;

    public ProviderRequestBudget(Clock clock,
            @Value("${archmind.provider-budget.concurrency:4}") int concurrency,
            @Value("${archmind.provider-budget.requests-per-second:20}") int requestsPerSecond,
            @Value("${archmind.provider-budget.max-wait:5s}") Duration maxWait) {
        if (concurrency < 1 || requestsPerSecond < 1 || !maxWait.isPositive()) {
            throw new IllegalArgumentException("Provider budget limits must be positive");
        }
        this.clock = clock;
        this.concurrency = concurrency;
        this.requestsPerSecond = requestsPerSecond;
        this.waitNanos = maxWait.toNanos();
    }

    public <T> T execute(URI origin, Supplier<T> request) {
        Window window = windows.computeIfAbsent(new Origin(origin), ignored -> new Window());
        // Catalog validation may already hold a database connection. A zero-time timed
        // acquire preserves semaphore fairness without queuing inside that transaction.
        long timeout = TransactionSynchronizationManager.isActualTransactionActive() ? 0 : waitNanos;
        long deadline = System.nanoTime() + timeout;
        try {
            window.checkCooldown(clock.instant());
            if (!window.slots.tryAcquire(timeout, TimeUnit.NANOSECONDS)) {
                window.checkCooldown(clock.instant());
                throw deferred(Duration.ofSeconds(1));
            }
            try {
                window.admit(deadline);
                return request.get();
            } catch (SourceClientException failure) {
                if (failure.failureType() != SourceFailureType.ADMISSION_DELAY
                        && failure.retryAfter() != null && failure.retryAfter().isPositive()) {
                    window.coolDown(clock.instant().plus(failure.retryAfter()));
                }
                throw failure;
            } finally {
                window.slots.release();
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw deferred(Duration.ofSeconds(1));
        }
    }

    private static SourceClientException deferred(Duration delay) {
        return new SourceClientException(SourceFailureType.ADMISSION_DELAY, "Provider request deferred", delay, null);
    }

    private record Origin(String scheme, String host, int port) {
        Origin(URI uri) {
            this(uri.getScheme().toLowerCase(Locale.ROOT), uri.getHost().toLowerCase(Locale.ROOT),
                    uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
        }
    }

    private final class Window {
        final Semaphore slots = new Semaphore(concurrency, true);
        final ArrayDeque<Instant> starts = new ArrayDeque<>();
        Instant resumeAt = Instant.MIN;

        synchronized void coolDown(Instant until) {
            if (until.isAfter(resumeAt)) {
                resumeAt = until;
                notifyAll();
            }
        }

        synchronized void checkCooldown(Instant now) {
            if (now.isBefore(resumeAt)) throw deferred(Duration.between(now, resumeAt));
        }

        // Only local rate windows are waited out. Provider cooldowns return directly to the queue.
        synchronized void admit(long deadline) throws InterruptedException {
            while (true) {
                if (Thread.interrupted()) throw new InterruptedException();
                Instant now = clock.instant();
                checkCooldown(now);
                while (!starts.isEmpty() && !starts.getFirst().plusSeconds(1).isAfter(now)) {
                    starts.removeFirst();
                }
                if (starts.size() < requestsPerSecond) {
                    starts.addLast(now);
                    return;
                }
                Duration delay = Duration.between(now, starts.getFirst().plusSeconds(1));
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) throw deferred(delay);
                TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, delay.toNanos()));
            }
        }
    }
}
