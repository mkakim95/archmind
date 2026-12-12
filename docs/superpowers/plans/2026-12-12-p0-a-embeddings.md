# A · Independent embeddings Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Finish source indexing and make structured and lexical results usable without waiting for a vector.

**Architecture:** The indexer owns publication. The embedding worker leases active chunks independently, and the query layer adds only matching ready vectors. Keep the existing model, dimensions and database.

**Tech Stack:** Java 21, Spring Boot 4.1.0, Spring JDBC, Flyway, PostgreSQL 18 + pgvector 0.8.5, Vue 3, TypeScript, JUnit and Vitest.

**Spec:** [P0 scope, decisions and acceptance tests](../specs/2026-12-12-company-p0.md)

## Global Constraints

- Keep one application, one JAR and PostgreSQL. Follow [AGENTS.md](../../../AGENTS.md).
- Keep capabilities behind adapters. Preserve repository, immutable commit, file and source range throughout. Unknowns stay explicit.
- Apply forward migrations after V36 in plan order. Use local doubles and disposable databases. No company credentials or live writes.
- Paths below use `J/` for `backend/src/main/java/kz/kazdream/archmind/`, `T/` for `backend/src/test/java/kz/kazdream/archmind/`, `M/` for `backend/src/main/resources/db/migration/` and `F/` for `frontend/src/`. Brace lists expand relative to their prefix.
- Run commands from the repository root. Follow the [verification and commit procedure](../specs/2026-12-12-company-p0.md#verification-and-commit-procedure) for every task.

---

## File map and state contract

- `J/indexing/` owns job, branch and catalog completion. `J/llm/` owns vector attempts. `J/retrieval/` owns lexical and semantic eligibility.
- `J/servicecatalog/` and `F/views/ServiceDetailsView.vue` report independent progress.
- No schema change is required in A. Keep V6, V7, V11 and V19 readable. Legacy pending rows get an explicit recovery path.

| Object | New normal transitions | Failure effect |
| --- | --- | --- |
| Indexing job | ACCEPTED → RUNNING → COMPLETED | Existing retry, cancellation and failure states |
| Indexed commit and catalog | RUNNING → SUCCEEDED | No vector callback can advance or fail them |
| Projection | Existing reconciliation request after publication | Incomplete until the matching projection is ready |
| Embedding | PENDING → READY or FAILED, retirement → DELETED | Provider retries affect this row only |

### Task A1 · Remove the lexical dependency first

**Files** Modify `J/retrieval/infrastructure/persistence/ChunkRetrievalQueries.java`. Create `T/retrieval/infrastructure/persistence/JdbcChunkAvailabilityIT.java` and `backend/src/test/resources/retrieval/chunk-availability.sql`. Extend `T/retrieval/application/HybridRetrievalServiceTest.java`.

**Interfaces** Keep `searchText(String, Set<UUID>, int)` and `searchSemantic(float[], Set<UUID>, int)` returning `List<RetrievalCandidate>`.

- [ ] Use the transaction setup from `JdbcFactLookupIT`. Seed one successful active service, a file, four chunks containing “resource”, and an evidence link per chunk. Give one chunk no embedding, one PENDING, one FAILED and one READY with a matching hash and a nonzero vector. Bind the fixture service UUID as `id` and use the real query adapter as `queries`.

```java
float[] vector = new float[768];
vector[0] = 1;
assertThat(queries.searchText("resource", Set.of(id), 10)).hasSize(4);
assertThat(queries.searchSemantic(vector, Set.of(id), 10)).hasSize(1);
```

- [ ] Run `./mvnw -Dtest=JdbcChunkAvailabilityIT test`. Expect one lexical match instead of four.
- [ ] In `searchText` remove the embedding join and its parameter binding. Keep the file, service, catalog and evidence checks. Keep the ready, model and hash conditions in `searchSemantic`.

```sql
FROM active_code_chunk chunk
JOIN indexed_file file ON file.id = chunk.indexed_file_id
JOIN registered_service service ON service.id = chunk.service_id
JOIN service_catalog_entry catalog ON catalog.service_id = chunk.service_id
WHERE chunk.service_id IN (:serviceIds) AND service.status = 'ACTIVE'
  AND catalog.last_indexing_status = 'SUCCEEDED'
  AND chunk.search_vector @@ websearch_to_tsquery('simple', :searchQuery)
```

- [ ] Repeat with a mismatched vector hash, retired file and out-of-scope service. Expect zero semantic results for each. Verify an embedding timeout leaves lexical evidence intact and direct facts still avoid model calls.
- [ ] Run `./mvnw -Dtest=JdbcChunkAvailabilityIT,HybridRetrievalServiceTest test`. Commit on green with `fix: make lexical retrieval independent of vector readiness`.

### Task A2 · Transfer job completion to the indexer

**Files** Modify `J/indexing/domain/IndexingJobStatus.java`, `J/indexing/application/{SingleIndexingWorker,IndexingJobLifecycle}.java`, `J/indexing/application/port/out/IndexingJobRepository.java`, `J/indexing/infrastructure/persistence/{JdbcIndexingJobRepository,JdbcIndexingJobLifecycleStore,JdbcIndexingBranchFrontier,JdbcIndexingJobLeasing,JdbcIndexingJobAcceptance,JdbcIndexingCatalogReconciler}.java`, `J/llm/application/{EmbeddingBatchWorker,port/out/EmbeddingWorkStore}.java` and `J/llm/infrastructure/JdbcEmbeddingWorkStore.java`. Remove `J/indexing/application/port/{in/EmbeddingJobHandlerPort,out/EmbeddingReadinessStore}.java` and `J/indexing/infrastructure/persistence/JdbcEmbeddingReadinessStore.java` after all callers migrate.

**Interfaces** Replace `embeddingPending` with `void analysisCompleted(IndexingJob job, IndexingProgress progress)`. Change repository completion to `void markCompleted(UUID jobId, IndexingProgress progress, Instant at)`. Keep `claimPending(int, Instant, Instant, UUID)` and drop jobId from `EmbeddingWork`.

- [ ] Extend `T/indexing/application/{IndexingJobLifecycleTest,SingleIndexingWorkerTest}.java` and `T/llm/application/EmbeddingBatchWorkerTest.java`. First invert the existing permanent failure expectation and test the new transition.

```java
assertThat(IndexingJobStatus.RUNNING.canTransitionTo(IndexingJobStatus.COMPLETED)).isTrue();
verify(jobs, never()).fail(JOB_ID, "EMBEDDING_FAILED");
```

- [ ] Run `./mvnw -Dtest=IndexingJobLifecycleTest,SingleIndexingWorkerTest,EmbeddingBatchWorkerTest test`. Expect the current worker to fail its owning job. After removing the callback, replace that mock assertion with a persisted job status check in A3.
- [ ] Persist final progress, check cancellation and the expected predecessor, advance the branch, mark the commit successful, and request linking in one transaction. Reuse the existing applied-versus-stale result. Change both SQL guards currently requiring EMBEDDING_PENDING to RUNNING. Preserve row-count checks, final counters, branch locks and stale ordering.

```java
@Transactional
public void analysisCompleted(IndexingJob job, IndexingProgress progress) {
    jobs.markCompleted(job.id(), progress, clock.instant());
    if (record(job, IndexingStatus.SUCCEEDED) == CatalogFrontierUpdateOutcome.APPLIED_TO_FRONTIER) {
        reconciliationRequests.request(job.serviceId(), job.indexedCommitId(), "INDEXING_SUCCEEDED");
        reconciliationRequests.requestAffectedBy(job.serviceId(), "RELATED_SERVICE_FACTS_CHANGED");
    }
}
```

- [ ] Decouple claim and result mapping from indexing jobs. Change both sides of the claim CTE to key by embedding ID. Permit unchanged active chunks originating at earlier commits. Keep attempts, lease expiry, availability time, model, active service and current repository checks. Use the following eligibility predicate with the existing claim lock and limit.

```sql
JOIN active_code_chunk chunk ON chunk.id = embedding.chunk_id
JOIN indexed_file file ON file.id = chunk.indexed_file_id
JOIN service_catalog_entry c ON c.service_id = chunk.service_id AND c.repository_id = file.repository_id
JOIN registered_service s ON s.id = c.service_id
WHERE s.status = 'ACTIVE' AND c.last_indexing_status = 'SUCCEEDED'
  AND embedding.source_content_hash = chunk.content_hash
  AND embedding.status = 'PENDING' AND embedding.model_identifier = :modelIdentifier
  AND embedding.available_at <= :claimedAt
  AND (embedding.claim_at IS NULL OR embedding.claim_at < :staleBefore)
```

- [ ] Remove `findCompletableJobs`, completion polling and job failure callbacks. When the embedding worker is disabled, leave rows pending. Keep per-row transient backoff and terminal failure codes. Guard all result writes by pending status, current claim token and live matching chunk hash. Ignore lost claims. Test a delayed vector after a rename and two jobs for one commit.
- [ ] Quarantine legacy EMBEDDING_PENDING runs at startup with old workers stopped. Mark affected jobs failed with `LEGACY_REINDEX_REQUIRED`, hide their uncertain catalog publication and request one pinned full rebuild through the existing manual path. Reuse or reopen a prior FULL job at that SHA under the existing uniqueness constraints. Force reanalysis, including unchanged files. Use the durable failure code on the legacy job as the recovery marker. Retry on a bounded schedule if the source provider is offline. When reopening that same job, persist the force-refresh reason through its lifecycle and stop retrying once a new successful publication covers the affected branch. No blanket success updates.
- [ ] Rerun the three unit suites, then `./mvnw clean verify`. Verify no live callback references remain. Commit with `refactor: publish analysis independently of the embedding worker`.

### Task A3 · Report partial readiness and prove recovery

**Files** Modify `J/servicecatalog/application/{ServiceCatalogService,ServiceIndexingStatusView}.java`, `J/llm/infrastructure/JdbcEmbeddingWorkStore.java`, `J/indexing/infrastructure/web/IndexingJobController.java`, `F/api/{types,indexing}.ts`, `F/views/ServiceDetailsView.vue`, `F/i18n/index.ts` and `README.md`. Create `J/llm/application/port/out/EmbeddingCoverageStore.java`, `T/llm/infrastructure/JdbcEmbeddingRecoveryIT.java`. Extend `F/__tests__/ServiceDetailsView.spec.ts`.

**Interfaces** Add service status field `embeddingCoverage` and scoped `POST /api/services/{id}/embeddings/retry` returning the count requeued. Apply C's maintenance check before company access.

- [ ] Test disabled mode with a pending backlog and a failed provider with a successful catalog publication. Use the existing service details mount fixture. Run `npm --prefix frontend test -- ServiceDetailsView` and expect a missing separate status.

```ts
expect(wrapper.text()).toContain('Semantic search disabled')
expect(wrapper.text()).not.toContain('Indexing failed')
```

- [ ] Return counts for active current chunks only. Handle a service with no chunks as zero eligible. Show disabled, catching up, ready or incomplete independently of index status. Translate both locales. Leave pending work dormant while disabled. Requeue only failed active matching rows under a new claim, resetting attempts, times and errors. Do not change indexed commit, job or projection.

```java
public interface EmbeddingCoverageStore {
    record Coverage(boolean enabled, long eligible, long ready, long pending, long failed) {}
    Coverage coverage(UUID serviceId);
    int requeueFailed(UUID serviceId);
}
```

- [ ] In the IT publish A then B with the worker disabled, simulate timeout and permanent failure on B, retry twice, replace one chunk and return a late vector. Assert both indexing jobs completed, exactly one retry took effect and only active hashes become searchable. Exercise upgrade from a pending job and restart during recovery.
- [ ] Run `./mvnw -Dtest=JdbcEmbeddingRecoveryIT,JdbcChunkAvailabilityIT test` and repeat the frontend test. Update README indexing, failure recovery and environment sections. Commit with `feat: expose independent semantic coverage and scoped retry`.
