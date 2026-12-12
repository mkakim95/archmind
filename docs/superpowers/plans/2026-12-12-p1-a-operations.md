# P1-A · Monitoring and recovery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the operator a reliable answer to which services are current, which have issues and how to recover them.

**Architecture:** Read the P0 publication, job, projection and embedding stores separately. Add aggregate Micrometer metrics and a paged operator view. Existing commands retain control of recovery.

**Tech Stack:** Java 21, Spring Boot 4.1.0, Spring JDBC, Flyway, PostgreSQL 18 + pgvector, Vue 3, TypeScript, JUnit and Vitest.

**Spec:** [P1 rollout and acceptance](../specs/2026-12-12-company-p1.md)

## Global Constraints

- Follow [AGENTS.md](../../../AGENTS.md). One application and database. Isolate provider and analyzer capabilities. Preserve immutable source ranges and distinguish incomplete evidence.
- P0-C remains deferred. Reuse existing operator controls in an isolated pilot. No new identity system, production access or live company calls.
- Paths use `J/` for `backend/src/main/java/kz/kazdream/archmind/`, `T/` for `backend/src/test/java/kz/kazdream/archmind/`, `F/` for `frontend/src/` and `M/` for `backend/src/main/resources/db/migration/`. Brace lists expand relative to the prefix.
- Run from the repository root. Apply the [test and commit procedure](../specs/2026-12-12-company-p1.md#test-and-commit-procedure) to each task. Migration numbers assume P0-D ends at V42. Rebase unapplied numbers onto the actual Flyway head.

---

## File map

`J/indexing/` reports attempt state, `J/linking/` reports exact projection readiness and `J/llm/` reports vector coverage. New `J/operations/` combines read-only summaries. Keep expensive per-service details out of metric collection. Extend the existing branch check record for measured head comparisons.

### A1 · Report a consistent operational snapshot

**Files** Create `M/V43__record_branch_observation.sql`, `J/operations/{application/OperationsQuery,infrastructure/persistence/JdbcOperationsQuery,infrastructure/web/OperationsController}.java` and `T/indexing/infrastructure/persistence/JdbcOperationsIT.java`. Modify `J/servicecatalog/{application/BranchReconciliationService,application/port/out/BranchIndexingPort,infrastructure/persistence/JdbcImportStore}.java` and `J/indexing/application/IncrementalIndexingScheduler.java`. Reuse `J/linking/infrastructure/persistence/JdbcProjectionReadinessQueryAdapter.java` and `J/servicecatalog/application/ServiceIndexingStatusView.java`.

**Interface** `OperationsQuery.Page read(int offset, int limit, Instant now)` backs `GET /api/operations/services?offset=0&limit=50`. Validate offset and bound pages to 1–100. Page contains `items`, `hasMore` and `asOf`. Each item includes service ID, publication SHA and generation, latest attempt, next retry, last heartbeat, projection state, vector counts and independent reason codes.

- [ ] Extend the existing `IndexDatabase` fixture. Publish A, accept B and let its heartbeat expire using a supplied clock. Run `./mvnw -Dtest=JdbcOperationsIT test`. Expect the new read model to be absent.

```java
tx.execute(s -> jobs.accept(incremental(A, B), Instant.now()));
var job = claim();
var row = new JdbcOperationsQuery(jdbc).read(0, 50, job.heartbeatAt().plusSeconds(121))
    .items().getFirst();
assertThat(row.publishedSha()).isEqualTo(A);
assertThat(row.reasons()).contains("LEASE_EXPIRED");
```

- [ ] Page catalog entries in stable name/UUID order, then batch-load statuses for the selected IDs under a read-only consistent snapshot. Include active services with no publication. Keep latest attempt distinct from the oldest waiting job and active claim. Use the same generation and contract checks as the projection readiness adapter. Reuse the eligibility rules from P0-A. Avoid multiplying counts through joins.

```sql
SELECT j.id, j.status, j.available_at,
       j.status = 'RUNNING' AND j.heartbeat_at + j.lease_duration < :now AS expired
FROM indexing_job j JOIN indexed_commit i ON i.id = j.indexed_commit_id
JOIN service_catalog_entry c ON c.indexed_branch_id = i.branch_id
WHERE c.service_id IN (:ids)
  AND j.status IN ('ACCEPTED','RETRYABLE','RUNNING')
```

- [ ] The current V42 branch check stores only timestamps and error codes. Return a typed observation from `BranchIndexingPort.reconcile` with the final sampled SHA, current repository and branch IDs and sample time. Persist it only if the source still matches and the sample is newer. Keep the previous observation as historical on failure. Never equate a successful enqueue with publication.

```sql
ALTER TABLE branch_head_check
  ADD COLUMN observed_repository_id uuid,
  ADD COLUMN observed_branch_id uuid,
  ADD COLUMN observed_sha git_commit_sha,
  ADD COLUMN observed_at timestamptz;
```

- [ ] Distinguish never indexed, failed latest attempt, blocked predecessor, expired lease, incomplete projection, disabled embeddings and failed vectors. Derive drift only from a timestamped successful provider head observation. If a check is absent, failed, overdue or for a different binding, report UNKNOWN. When the observed SHA equals the pending tip but differs from the published SHA, report CATCHING_UP. Never poll a provider on a page read. A quiet repository with an old commit can be current.
- [ ] Test simultaneous conditions, same-SHA refresh, inactive service, missing vector, provider outage and empty page. Keep raw failure details, claim tokens and source content out. Repeat the IT and `JdbcServiceIndexingStatusIT`. Commit `feat: expose independent publication and work health`.

### A2 · Establish the baseline and alerts

**Files** Create `M/V43__record_branch_observation.sql`, `J/operations/infrastructure/OperationsMetrics.java`, `T/operations/infrastructure/OperationsMetricsTest.java` and `docs/operations.md`. Modify `J/indexing/application/{IndexingJobLifecycle,SingleIndexingWorker}.java`, `J/linking/application/SingleArchitectureReconciliationWorker.java`, `J/llm/application/EmbeddingBatchWorker.java` and `J/source/infrastructure/SourceProviderHttpExchange.java`.

**Interface** `void recordAttempt(String result, Duration elapsed)` uses a fixed outcome enum at the call boundary. Sample DB gauges every 30 seconds by default. A scrape reads the last sample without issuing queries.

- [ ] Use a SimpleMeterRegistry. Verify one committed completion, zero completions after transaction rollback and no service-specific dimensions. Run `./mvnw -Dtest=OperationsMetricsTest test` before instrumentation.

```java
var registry = new SimpleMeterRegistry();
var meters = new OperationsMetrics(registry);
meters.recordAttempt("completed", Duration.ofSeconds(3));
var timer = registry.get("archmind.index.attempt").tag("result","completed").timer();
assertThat(timer.count()).isOne();
assertThat(timer.getId().getTags()).hasSize(1);
```

- [ ] Record transaction outcomes after commit. Include recovery and same-SHA refreshes. Sample eligible queue depth and oldest wait, expired leases, failed projections, vector backlog, unavailable head checks and last successful sample age. Record separate request throttling, claim-to-finish, accepted-to-publication and publication-to-ready timings. Use source delivery time only where retained, never substitute Git authored time for push receipt.

```java
Timer.builder("archmind.index.attempt").tag("result", result)
    .publishPercentileHistogram().register(registry).record(elapsed);
```

- [ ] Keep tags bounded to stage, provider enum and normalized outcome as applicable. Do not add paths, SHAs, messages, service names or IDs. Retain a failed sample's timestamp so missing data cannot appear healthy. Document suggested pilot alerts for a waiting job over five minutes, expired lease across two samples, projection failure and no sample for two minutes. Suppress vector backlog alerts while disabled.
- [ ] Verify a sample with 100 synthetic services has the same series count as one service for equivalent outcomes. Capture concurrency-one measurements per the spec, including DB wait and memory. Repeat tests and verify the authenticated Prometheus response in the isolated harness. Commit `feat: measure indexing and projection delays`.

### A3 · Give operators a recovery workflow

**Files** Create `F/{api/operations.ts,views/OperationsView.vue,__tests__/OperationsView.spec.ts}`. Modify `F/{App.vue,router/index.ts,i18n/index.ts,views/ServiceDetailsView.vue}`, `docs/operations.md` and `README.md`.

**Interface** Use A1's page and `F/composables/useBoundedPoll.ts`. Link to existing service details actions. No new mutation or bulk replay endpoint.

- [ ] Mock a failed B with A still published. Mount the page in English, then repeat in Russian. Run `npm --prefix frontend test -- OperationsView`. Expect a missing component.

```ts
expect(wrapper.get('[data-test="published"]').text()).toContain('aaaaaaaa')
expect(wrapper.get('[data-test="attempt"]').text()).toContain('Failed')
expect(wrapper.find('[data-test="retry-index-on-vector-error"]').exists()).toBe(false)
```

- [ ] Show publication and latest attempt side by side with the sample time. Pause polling on unmount and hidden tabs. Preserve the previous page on failure with a stale marker. Use a typed recommendation based on the relevant error.

```ts
const recovery = { VECTOR_FAILED: 'retryVectors', LEASE_EXPIRED: 'waitForReclaim',
  ATTEMPT_FAILED: 'reviewFailure', HEAD_UNKNOWN: 'checkProvider' } as const
```

- [ ] Document what to verify after retry, when to wait for automatic reclaim and when a full reindex is justified. Include a restore drill against a disposable backup copy, checking grants already in P0-D, service revisions, citations, projection and pending work before reconnecting any worker. Never recommend direct frontier edits.
- [ ] Test stale response ordering, empty states, paging and disabled vectors. Run `npm --prefix frontend test -- OperationsView ServiceDetailsView` and `npm --prefix frontend run build`. Commit `feat: show operational status and safe recovery guidance`.
