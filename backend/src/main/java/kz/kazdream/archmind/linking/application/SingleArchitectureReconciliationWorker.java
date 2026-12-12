package kz.kazdream.archmind.linking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import kz.kazdream.archmind.linking.LinkingContract;
import kz.kazdream.archmind.linking.LinkingProperties;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkResolver;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkingFactQueryPort;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureProjectionStore;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureReconciliationJobStore;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactAccess;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactHydrator;
import kz.kazdream.archmind.linking.domain.ArchitectureReconciliationJob;
import kz.kazdream.archmind.linking.domain.InteractionCandidate;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SingleArchitectureReconciliationWorker {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(SingleArchitectureReconciliationWorker.class);

    private final ArchitectureReconciliationJobStore jobs;
    private final ArchitectureLinkingFactQueryPort facts;
    private final ArchitectureProjectionStore projections;
    private final ArchitectureResolverRegistry registry;
    private final LinkingProperties properties;
    private final Clock clock;
    private final AtomicBoolean executing = new AtomicBoolean();

    public SingleArchitectureReconciliationWorker(
            ArchitectureReconciliationJobStore jobs,
            ArchitectureLinkingFactQueryPort facts,
            ArchitectureProjectionStore projections,
            ArchitectureResolverRegistry registry,
            LinkingProperties properties) {
        this(jobs, facts, projections, registry, properties, Clock.systemUTC());
    }

    public SingleArchitectureReconciliationWorker(
            ArchitectureReconciliationJobStore jobs,
            ArchitectureLinkingFactQueryPort facts,
            ArchitectureProjectionStore projections,
            ArchitectureResolverRegistry registry,
            LinkingProperties properties,
            Clock clock) {
        this.jobs = jobs;
        this.facts = facts;
        this.projections = projections;
        this.registry = registry;
        this.properties = properties;
        this.clock = clock;
    }

    public boolean runOne() {
        if (!executing.compareAndSet(false, true)) {
            return false;
        }
        try {
            Instant now = clock.instant();
            var claimed = jobs.claimNext(now, now.minus(properties.leaseDuration()));
            if (claimed.isEmpty()) {
                return false;
            }
            Result result = execute(claimed.get());
            OperationsMetrics.GLOBAL.projectionAttempt(result, Duration.between(now, clock.instant()));
            return true;
        } finally {
            executing.set(false);
        }
    }

    private Result execute(ArchitectureReconciliationJob job) {
        LOGGER.info(
                "Architecture reconciliation started service={} job={} commit={} generation={} attempt={}",
                job.serviceId(), job.id(), job.indexedCommitId(), job.generation(), job.attemptCount());
        try (ArchitectureReconciliationLeaseHeartbeat heartbeat =
                ArchitectureReconciliationLeaseHeartbeat.start(
                        jobs,
                        job,
                        clock,
                        properties.heartbeatInterval(),
                        properties.leaseDuration())) {
            LinkingFactAccess access = facts.open(
                    job.serviceId(), job.indexedCommitId(), registry.requiredFacts());
            List<ResolvedInteraction> interactions =
                    resolve(access.context(), access.hydrator());
            if (!heartbeat.ownsLease()) {
                warnLostOwnership(job, "publish");
                return Result.LEASE_LOST;
            }
            boolean published = projections.replace(
                    job.serviceId(),
                    job.indexedCommitId(),
                    job.generation(),
                    LinkingContract.ANALYSIS_VERSION,
                    registry.version(),
                    interactions);
            Instant completedAt = clock.instant();
            // Stops renewing before the terminal transition so a renewal cannot race it.
            heartbeat.close();
            if (!published) {
                if (!jobs.markSuperseded(
                        job.id(),
                        job.attemptCount(),
                        "Projection frontier advanced while resolver was running",
                        completedAt)) {
                    warnLostOwnership(job, "mark superseded");
                    return Result.LEASE_LOST;
                }
                LOGGER.info(
                        "Architecture reconciliation superseded service={} job={} generation={}",
                        job.serviceId(), job.id(), job.generation());
                return Result.SUPERSEDED;
            }
            if (!jobs.markCompleted(job.id(), job.attemptCount(), completedAt)) {
                warnLostOwnership(job, "mark completed");
                return Result.LEASE_LOST;
            }
            LOGGER.info(
                    "Architecture reconciliation completed service={} job={} generation={} interactions={}",
                    job.serviceId(), job.id(), job.generation(), interactions.size());
            return Result.COMPLETED;
        } catch (RuntimeException failure) {
            return handleFailure(job, failure);
        }
    }

    private List<ResolvedInteraction> resolve(
            LinkingContext context, LinkingFactHydrator hydrator) {
        List<ResolvedInteraction> result = new ArrayList<>();
        Set<String> identities = new HashSet<>();
        for (ArchitectureLinkResolver resolver : registry.resolvers()) {
            List<InteractionCandidate> candidates = resolver.resolve(context, hydrator);
            if (candidates == null) {
                throw new IllegalStateException("resolver returned null: " + resolver.name());
            }
            for (InteractionCandidate candidate : candidates) {
                try {
                    if (candidate == null) {
                        throw new IllegalArgumentException(
                                "resolver returned a null interaction candidate");
                    }
                    ResolvedInteraction interaction = candidate.toResolvedInteraction(
                            context.serviceId(), resolver.name(), resolver.version());
                    if (!identities.add(interaction.stableKey())) {
                        throw new IllegalArgumentException(
                                "multiple resolvers emitted interaction stable key: "
                                        + interaction.stableKey());
                    }
                    result.add(interaction);
                } catch (RuntimeException failure) {
                    warnInvalidInteraction(context, resolver, candidate, failure);
                }
            }
        }
        result.sort(Comparator.comparing(ResolvedInteraction::stableKey));
        return List.copyOf(result);
    }

    private void warnInvalidInteraction(
            LinkingContext context,
            ArchitectureLinkResolver resolver,
            InteractionCandidate candidate,
            RuntimeException failure) {
        String detail = failure.getMessage() == null
                ? failure.getClass().getSimpleName()
                : failure.getMessage();
        LOGGER.warn(
                "Architecture reconciliation discarded invalid interaction service={} resolver={} stableKey={} reason={}",
                context.serviceId(),
                resolver.name(),
                stableKey(candidate),
                detail);
    }

    private static String stableKey(InteractionCandidate candidate) {
        if (candidate == null) {
            return "<unknown>";
        }
        try {
            String stableKey = candidate.stableKey();
            return stableKey == null ? "<unknown>" : stableKey;
        } catch (RuntimeException failure) {
            return "<unavailable>";
        }
    }

    private Result handleFailure(ArchitectureReconciliationJob job, RuntimeException failure) {
        String detail = failure.getClass().getSimpleName() + ": "
                + (failure.getMessage() == null ? "unspecified failure" : failure.getMessage());
        Instant now = clock.instant();
        if (job.attemptCount() >= properties.maxAttempts()) {
            if (!jobs.markFailed(job.id(), job.attemptCount(), detail, now)) {
                warnLostOwnership(job, "mark failed");
                return Result.LEASE_LOST;
            }
            LOGGER.error(
                    "Architecture reconciliation failed service={} job={} generation={} attempts={}",
                    job.serviceId(), job.id(), job.generation(), job.attemptCount(), failure);
            return Result.FAILED;
        } else {
            if (!jobs.markRetryable(
                    job.id(),
                    job.attemptCount(),
                    detail,
                    now.plus(properties.retryDelay()),
                    now)) {
                warnLostOwnership(job, "mark retryable");
                return Result.LEASE_LOST;
            }
            LOGGER.warn(
                    "Architecture reconciliation will retry service={} job={} generation={} attempt={}",
                    job.serviceId(), job.id(), job.generation(), job.attemptCount(), failure);
            return Result.RETRYABLE;
        }
    }

    private void warnLostOwnership(ArchitectureReconciliationJob job, String operation) {
        LOGGER.warn(
                "Architecture reconciliation skipped operation={} because lease ownership was lost service={} job={} generation={} attempt={}",
                operation,
                job.serviceId(),
                job.id(),
                job.generation(),
                job.attemptCount());
    }
}
