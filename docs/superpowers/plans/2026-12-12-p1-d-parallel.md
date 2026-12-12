# P1-D · Bounded parallel indexing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Process independent repositories concurrently while preserving ordered, atomic publication for each branch.

**Architecture:** Use a single in-process dispatcher and the existing PostgreSQL job claims. Bound provider traffic across indexing, discovery and environment work. Measure against A before changing the default.

**Tech Stack:** Java 21, Spring Boot 4.1.0, Spring JDBC, Flyway, PostgreSQL 18 + pgvector, Vue 3, TypeScript, JUnit and Vitest.

**Spec:** [P1 rollout and acceptance](../specs/2026-12-12-company-p1.md)

## Global Constraints

- Follow [AGENTS.md](../../../AGENTS.md). One application and database. Isolate provider and analyzer capabilities. Preserve immutable source ranges and distinguish incomplete evidence.
- P0-C remains deferred. Reuse existing operator controls in an isolated pilot. No new identity system, production access or live company calls.
- Paths use `J/` for `backend/src/main/java/kz/kazdream/archmind/`, `T/` for `backend/src/test/java/kz/kazdream/archmind/`, `F/` for `frontend/src/` and `M/` for `backend/src/main/resources/db/migration/`. Brace lists expand relative to the prefix.
- Run from the repository root. Apply the [test and commit procedure](../specs/2026-12-12-company-p1.md#test-and-commit-procedure) to each task. Migration numbers assume P0-D ends at V42. Rebase unapplied numbers onto the actual Flyway head.

---

## File map and limits

`J/analysis/` owns thread isolation. `J/indexing/` owns admission, job leases and scheduling fairness. `J/source/` enforces a shared request budget per configured provider origin. Preserve separate linking and embedding workers. No extra message broker or multi-instance rollout.

### D1 · Make analyzer execution independent

**Files** Modify `J/analysis/java/JavaRestFileAnalyzer.java`. Audit `J/analysis/{java/JavaEventDataFileAnalyzer,asyncapi/AsyncApiFileAnalyzer,sql/SqlSchemaFileAnalyzer}.java` and `J/indexing/application/{AnalyzerPipeline,SnapshotFileReader}.java`. Create `T/indexing/application/ConcurrentAnalysisTest.java`.

**Interface** Keep `FileAnalyzer.analyze` and `AnalyzerPipeline.prepareContext` signatures. Every parser, context collector, snapshot cache and mutable extraction accumulator must belong to a single invocation or job.

- [ ] In the test build two synthetic repositories with identical relative paths and different endpoints, topics and configuration. Use a barrier to start two jobs on the same analyzer beans. Compare both results with independently computed sequential oracles over repeated runs. Run `./mvnw -Dtest=ConcurrentAnalysisTest test`. Also assert a fresh parser is obtained per parse through a test factory so detection does not depend on reproducing a race.

```java
try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
    var left = pool.submit(() -> { start.await(5, TimeUnit.SECONDS); return pipeline.analyze(a, ctxA); });
    var right = pool.submit(() -> { start.await(5, TimeUnit.SECONDS); return pipeline.analyze(b, ctxB); });
    assertThat(left.get(10, TimeUnit.SECONDS)).isEqualTo(expectedA);
    assertThat(right.get(10, TimeUnit.SECONDS)).isEqualTo(expectedB);
}
```

- [ ] Replace the shared REST parser field with a supplier invoked per parse. Keep a public no-arg constructor delegating to a package-private constructor with a Supplier<JavaParser> and expose the factory test in `T/analysis/java/JavaRestFileAnalyzerTest.java`. Do not serialize all parsing with a global lock. Keep immutable registries shared and collect declarations independently per pass.

```java
private static JavaParser newParser() {
    return new JavaParser(new ParserConfiguration()
        .setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
}
```

- [ ] Verify no cross-job evidence, mutable file inputs or shared temp state. Include unsupported input and malformed content in only one task. Rerun the concurrency test, `JavaRestFileAnalyzerTest,ContextInvalidationTest,AnalyzerPipelineTest`. Commit `fix: isolate parser state across indexing attempts`.

### D2 · Budget provider requests before increasing job concurrency

**Files** Create `J/source/infrastructure/ProviderRequestBudget.java` and `T/source/infrastructure/ProviderRequestBudgetTest.java`. Modify `J/source/infrastructure/{SourceProviderHttpExchange,gitea/GiteaClientConfiguration,github/GitHubClientConfiguration,gitlab/GitLabClientConfiguration}.java`, `J/indexing/application/SingleIndexingWorker.java` and `backend/src/main/resources/application.yml`.

**Interface** `<T> T execute(URI origin, Supplier<T> request)` wraps a single provider request, including payload consumption. Share per-origin state across paths, page reads, retries, Git discovery and B. Proposal for the pilot is four concurrent reads per provider and an independently configurable request rate.

- [ ] Use a fake clock, stub response supplier and latches. Run a blocked file read, scan and configuration fetch against one origin. Count peak requests, then inject a provider retry delay. Run `./mvnw -Dtest=ProviderRequestBudgetTest test` before implementation.

```java
assertThat(peak.get()).isLessThanOrEqualTo(4);
assertThatThrownBy(() -> budget.execute(origin, duringCooldown))
    .isInstanceOf(SourceClientException.class);
verify(duringCooldown, never()).get();
```

- [ ] Share one injected limiter per normalized configured origin. Enforce fair simultaneous permits and an independent rate window. Use a bounded interruptible wait, release in finally, honor `SourceClientException.retryAfter()` across all callers and return a retryable result with a due time instead of sleeping through a long cooldown. Keep database transactions out of the wait. Prevent provider names or raw URLs becoming metric labels.

```java
Duration delay = failure.retryAfter() == null ? configuredDelay :
    configuredDelay.compareTo(failure.retryAfter()) >= 0 ? configuredDelay : failure.retryAfter();
Instant nextAttempt = clock.instant().plus(delay);
```

- [ ] Ensure local admission delays do not exhaust provider failure retries, stale tasks cannot hold permits after cancellation and an unrelated provider continues. Confirm all three source clients use the same path for streamed or binary reads. Test disabled discovery and an interrupted waiter. Repeat the budget suite and existing provider client tests. Commit `feat: share bounded provider traffic across background jobs`.

### D3 · Dispatch bounded work and keep one writer per branch

**Files** Create `J/indexing/{application/IndexDispatcher,infrastructure/IndexWorkerProperties}.java`, `T/indexing/{application/IndexDispatcherTest,infrastructure/persistence/JdbcParallelIndexIT}.java`. Modify `J/indexing/application/{SingleIndexingWorker,IndexingProgressTracker}.java`, `J/indexing/infrastructure/persistence/{JdbcIndexingJobLeasing,JdbcIndexingJobSupersession}.java` and `backend/src/main/resources/application.yml`.

**Interface** Move the scheduled `poll()` to the dispatcher. Keep `boolean runOne()` synchronous for the admitted task and existing tests. Default `ARCHMIND_INDEXING_WORKERS=1`, pilot options 2 and 4. Validate the configured cap at startup.

- [ ] Hold the first attempt with a latch. Enqueue A→B and B→C for the same branch and a separate second repository. Use separate transactions and database connections. Run `./mvnw -Dtest=IndexDispatcherTest,JdbcParallelIndexIT test`. Expect the existing process-wide gate to prevent the second independent claim.

```java
dispatcher.poll();
assertThat(twoIndependentJobsStarted.await(5, TimeUnit.SECONDS)).isTrue();
assertThat(peak.get()).isEqualTo(2);
assertThat(overlapOnSameBranch.get()).isFalse();
```

- [ ] Replace the worker's singleton busy flag and scheduled annotation together. Acquire an executor slot before any DB claim. Submit at most the configured number of attempts per poll even if there is no work. Reject rather than queue excess submissions. Release on exceptions, no work, lost leases and executor shutdown.

```java
for (int i = 0; i < workers && slots.tryAcquire(); i++) {
    try {
        executor.execute(() -> {
            try { worker.runOne(); } finally { slots.release(); }
        });
    } catch (RejectedExecutionException stopped) {
        slots.release();
        break;
    }
}
```

- [ ] Keep existing catalog, branch and job row locks, predecessor checks, token checks and recovery. Preserve claim renewal during slow provider calls. Exercise concurrent supersession and affected-peer linking for lock ordering. Replace unconditional FULL priority with oldest eligible work after expired-lease recovery, with stable tie breakers. Preserve explicit supersession rules. A stream of manual jobs cannot starve incremental work.
- [ ] Stop new claims on shutdown, wait for active jobs within the configured grace period, then interrupt outstanding tasks. Leave unfinished work recoverable by lease expiry. Test delayed heartbeats, shutdown, failed job alongside successful one, same-SHA refresh, duplicate delivery and a late worker. Rerun both suites plus `JdbcIndexStageIT,JdbcIndexPublicationIT,JdbcWebhookConvergenceIT,JdbcProjectionPublicationIT`. Commit `feat: dispatch independent branch indexing jobs concurrently`.

### D4 · Measure capacity and select a safe pilot setting

**Files** Create `T/indexing/infrastructure/persistence/JdbcIndexCapacityIT.java`, extend `docs/operations.md` and `README.md`.

**Interface** Opt-in test reads `-Dpilot.workers`, simulates provider latency with controlled responses, and writes measurements only under `target/`. Use the same seed and workload per run.

- [ ] Create 100 synthetic registered repositories, including one large repository, a webhook burst, a rate-limited origin and a forced lease loss. Run once at one worker before testing higher limits. Assert the final normalized facts, evidence, branch order and job totals match the sequential reference.

```bash
for workers in 1 2 4
do
  ./mvnw -Dtest=JdbcIndexCapacityIT -Dpilot.workers="$workers" test || exit 1
done
```

- [ ] Record p50/p95 wait, publish and search times, total completion time, provider concurrency and throttles, GC, heap, stage storage, connection wait, missed heartbeats and linking backlog. Include `workers × snapshotContentCache` and `workers × snapshotPrefetchWindow` in the capacity estimate. These exclude parser memory and other consumers.
- [ ] Repeat three times per setting. Adopt the smallest setting meeting the pilot gates in the spec. Keep one worker on any correctness regression, exhausted connection pool, unexpected lease loss or inconclusive result. Revert by restoring the worker setting and draining active work. Commit `test: compare indexing capacity and publication equivalence`.
