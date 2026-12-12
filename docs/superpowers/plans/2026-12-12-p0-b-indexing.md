# B · Reliable incremental indexing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Publish one consistent source revision at a time and make incremental results agree with clean analysis.

**Architecture:** Stage analyzed changes per attempt in PostgreSQL and apply them atomically through the current file writer. Analyzers declare inputs and provenance. Use a pinned snapshot when incremental dependencies cannot be proven complete.

**Tech Stack:** Java 21, Spring Boot 4.1.0, Spring JDBC, Flyway, PostgreSQL 18 + pgvector 0.8.5, Vue 3, TypeScript, JUnit and Vitest.

**Spec:** [P0 scope, decisions and acceptance tests](../specs/2026-12-12-company-p0.md)

## Global Constraints

- Keep one application, one JAR and PostgreSQL. Follow [AGENTS.md](../../../AGENTS.md).
- Keep capabilities behind adapters. Preserve repository, immutable commit, file and source range throughout. Unknowns stay explicit.
- Apply forward migrations after V36 in plan order. Use local doubles and disposable databases. No company credentials or live writes.
- Paths below use `J/` for `backend/src/main/java/kz/kazdream/archmind/`, `T/` for `backend/src/test/java/kz/kazdream/archmind/`, `M/` for `backend/src/main/resources/db/migration/` and `F/` for `frontend/src/`. Brace lists expand relative to their prefix.
- Run commands from the repository root. Follow the [verification and commit procedure](../specs/2026-12-12-company-p0.md#verification-and-commit-procedure) for every task.

---

## File map and decisions

- `J/indexing/application/` computes changes. `J/indexing/infrastructure/persistence/` stages deltas and enforces exclusive publication. `J/servicecatalog/` distinguishes the last publication from an attempt.
- `J/analysis/` declares context contributions and source roles. `J/source/` reports complete comparisons. `J/linking/` remains asynchronous and commit-checked.
- Existing V8 allows one live file per repository path. Existing V32/V33 views and JDBC queries rely on successful catalog status. Adding a second active file or simply relaxing reader predicates would expose mixed data. Keep the current live tables and apply staged writes inside a single transaction. Measure transaction duration, WAL and disk use on the largest pilot repository before expansion.

### Task B1 · Stage replacements and deletions under an attempt lease

**Files** Create `M/V37__stage_index_changes.sql`, `J/indexing/application/port/out/IndexStage.java`, `J/indexing/infrastructure/persistence/JdbcIndexStage.java`, `T/indexing/infrastructure/persistence/JdbcIndexStageIT.java`. Modify `J/indexing/infrastructure/persistence/{JdbcIndexingJobLeasing,JdbcIndexingJobLifecycleStore,JdbcIndexingJobReader,JdbcIndexingJobRepository,JdbcIndexingFileStore}.java`, `J/indexing/domain/IndexingJob.java`, `J/indexing/application/{IndexingProgressTracker,port/out/IndexingJobRepository}.java`.

**Interfaces** Add a fresh UUID `claimToken` to each running job, including lease recovery. Pass it into heartbeat, staging, terminal writes and publication. In particular, evolve A2 to `void markCompleted(UUID jobId, UUID claimToken, IndexingProgress progress, Instant at)` and update `IndexingJobLifecycle` and its tests in this task. Job ID alone cannot distinguish a reclaimed attempt.

- [ ] In the IT use two JDBC connections to claim, expire and reclaim one job. Stage a removal with the first token. Assert the live file remains visible and the old token loses write access. Run `./mvnw -Dtest=JdbcIndexStageIT test` and expect missing staging support.

```java
assertThat(second.claimToken()).isNotEqualTo(first.claimToken());
assertThat(stage.tryDelete(first.id(), first.claimToken(), "src/A.java")).isFalse();
assertThat(stage.tryDelete(second.id(), second.claimToken(), "src/A.java")).isTrue();
```

- [ ] Add the token and a per-path stage. Use a versioned, typed JSON payload for replacements containing content hash, size, language, parser signature, analysis including approved chunks and technology signals. Never serialize the raw input file, configuration text or credentials. Persist deletions separately from target replacements. A replacement wins for a destination also removed in the same diff.

```sql
ALTER TABLE indexing_job ADD COLUMN claim_token uuid;
CREATE TABLE index_stage (
  job_id uuid REFERENCES indexing_job(id) ON DELETE CASCADE,
  claim_token uuid NOT NULL,
  path text NOT NULL,
  action text NOT NULL CHECK (action IN ('DELETE','REPLACE')),
  payload jsonb,
  PRIMARY KEY (job_id, claim_token, path),
  CHECK ((action = 'DELETE') = (payload IS NULL))
);
```

- [ ] Implement `boolean tryDelete(UUID jobId, UUID claimToken, String path)` and `boolean tryReplace(UUID jobId, UUID claimToken, String path, String payloadJson)` with a locked RUNNING job check. Reject cancelled, expired and mismatched claims. Use idempotent upserts. Read staged rows in bounded path-ordered pages by token. Remove abandoned rows on reclaim, terminal failure, cancellation and success.
- [ ] Extract immutable file metadata from the existing writer so replay needs no provider read or raw text. Round-trip replacement JSON for a source, a configuration and a declaration with no facts. Verify rejection of unsupported payload versions and no secrets in serialized data.
- [ ] Rerun the IT and `./mvnw -Dtest=IndexingProgressTrackerTest,SingleIndexingWorkerTest test`. Commit with `feat: stage analysis changes under a fenced indexing lease`.

### Task B2 · Publish the stage and retain the previous revision on failure

**Files** Modify `J/indexing/application/{SingleIndexingWorker,IndexingJobLifecycle}.java`, `J/indexing/infrastructure/persistence/{JdbcIndexingBranchFrontier,JdbcIndexingJobAcceptance,JdbcIndexingJobSupersession,JdbcIndexingCatalogReconciler,JdbcIndexingTechnologySummaryStore}.java`, `J/servicecatalog/infrastructure/persistence/{CatalogStatusWriter,CatalogSourceWriter}.java`, `J/servicecatalog/application/{ServiceCatalogService,ServiceIndexingStatusView}.java`, `F/api/types.ts`, `F/views/ServiceDetailsView.vue`, `F/i18n/index.ts`. Create `J/indexing/application/IndexPublication.java` and `T/indexing/infrastructure/persistence/JdbcIndexPublicationIT.java`.

**Interfaces** `void IndexPublication.apply(IndexingJob job)` runs inside A2's `analysisCompleted` transaction. Return `lastIndexedCommit` and published `lastIndexingStatus` separately from `latestAttemptStatus` and `latestAttemptCommit` on status reads.

- [ ] Seed A with two files. Pause B after staging one replacement and a deletion. Read fact search, chats' evidence lookup and projection from another connection. Fail publication after the first write. Assert the following query still returns A and SUCCEEDED during staging and after rollback. Run `./mvnw -Dtest=JdbcIndexPublicationIT test` first to expose the live mutation or status change.

```sql
SELECT c.last_indexed_commit, c.last_indexing_status, f.path, f.commit_sha
FROM service_catalog_entry c JOIN indexed_file f ON f.repository_id = c.repository_id
WHERE c.service_id = :serviceId AND f.retired_at IS NULL ORDER BY f.path
```

- [ ] Replace every live mutation in the worker with stage writes, including excluded paths, rename sources and full-run drift. Remove live cleanup from the exception path. Lock branch, catalog and job consistently. Validate token, current source, predecessor, cancellation and lease before replay. Use the persisted published branch head as predecessor even when newer work is queued.
- [ ] Apply deletes, then replacements through the existing writer in bounded pages. Run cleanup and technology summary once. Abort the entire transaction on any writer error. Neither provider calls nor model calls belong inside publication.

```java
// Inside the transactional analysisCompleted method, after the locked claim check
publication.apply(job);
files.removeUnsupportedFacts(job.serviceId());
technologySummaries.recordTechnologySummary(job, clock.instant());
jobs.markCompleted(job.id(), job.claimToken(), progress, clock.instant());
```

- [ ] Persist catalog success and enqueue self and affected peers in that transaction. Supersession must reject stale work **before** mutation. A valid intermediate predecessor can publish even with a later job queued. Never commit mutations if the catalog rejects the publication. Keep the previous success during later attempts. Derive attempt status from jobs. For same-SHA refreshes keep the published indexed_commit successful while the new attempt is queued. Key publication and projection refresh by generation as well as commit, including refreshes where the SHA is unchanged. Reset publication immediately on source replacement and exclude deactivated services. Preserve immutable historical citations.
- [ ] Keep projection readiness tied to the exact published commit and generation. While linking catches up, show incomplete coverage. Use a consistent read snapshot for multi-query retrieval or revalidate the publication ID before returning. Never span a model call with a database lock.
- [ ] Treat a failed changed file or required context parse as incomplete. Record diagnostics, keep the previous revision and fail the attempt. Preserve unsupported-file handling and distinguish true analyzer failures from valid empty results. This tightens current tolerance semantics. Document that thresholds now control early abort only. Quarantine pre-upgrade partial or failed attempts until a forced rebuild succeeds.
- [ ] Test successful B, cancelled B, successor C queued before B completes, stale worker after reclaim, failed replay, same-SHA manual refresh, rename swaps and deletion of one of two evidence sources. Verify no partial projection or stale vector. Run the IT and `npm --prefix frontend test -- ServiceDetailsView`. Commit with `feat: publish staged source revisions atomically`.

### Task B3 · Invalidate dependent analysis when context changes

**Files** Create `M/V38__track_analysis_inputs.sql`, `J/indexing/domain/analysis/AnalysisInput.java`, `T/indexing/application/ContextInvalidationTest.java` and `T/indexing/infrastructure/persistence/JdbcIncrementalParityIT.java`. Modify `J/indexing/application/{AnalyzerPipeline,SingleIndexingWorker,port/out/FileAnalyzer,port/out/RepositoryContextCollector}.java`, `J/indexing/domain/analysis/RepositoryAnalysisContext.java`, `J/indexing/infrastructure/persistence/{JdbcIndexingFileStore,JdbcIndexingAnalysisContextStore}.java`, `J/analysis/java/{JavaEventDataFileAnalyzer,SpringConfigurationFileAnalyzer,JavaEventDataResolvedValues,JpaCapabilityExtractor,KafkaCapabilityExtractor}.java`.

**Interfaces** An adapter reports immutable input references with namespaced keys, digests and evidence. Use an empty origins list for a missing key and all contributing origins for a conflict. Record unresolved lookups too. Keep current AsyncAPI companion behavior. Default capability declarations produce no dependencies.

- [ ] Start with a fixture containing an unchanged listener and only a property value change. Test a clean full pass at B against incremental A→B. Assert matching facts and the new configuration and Java evidence. Use the clean analysis below as the oracle. For the IT seed the same listener at A with `events.resource.topic=resource.changed.v1`, run the real worker with a configuration-only diff at B, and load `incrementalTopicNames` from the active topic nodes for that service. Expect stale data before the fix with `./mvnw -Dtest=ContextInvalidationTest,JdbcIncrementalParityIT test`.

```java
String listener = """
    import org.springframework.kafka.annotation.KafkaListener;
    class Consumer {
        @KafkaListener(topics = "${events.resource.topic}")
        void receive(String payload) {}
    }
    """;
UUID service = UUID.randomUUID(), repo = UUID.randomUUID();
var pipeline = new AnalyzerPipeline(List.of(new SpringConfigurationFileAnalyzer(),
    new JavaEventDataFileAnalyzer()));
var file = new IndexingFileInput(service, repo, "main", "Consumer.java", "b".repeat(40), listener);
var config = new IndexingFileInput(service, repo, "main", "application.properties",
    file.commitSha(), "events.resource.topic=resource.changed.v2");
var fresh = pipeline.analyze(file, pipeline.prepareContext(List.of(file, config)));
assertThat(fresh.nodes()).extracting(AnalyzedNode::displayName)
    .contains("resource.changed.v2").doesNotContain("resource.changed.v1");
assertThat(incrementalTopicNames).containsExactly("resource.changed.v2");
```

- [ ] Store contributions and consumed keys per indexed file with a reverse index on repository, analyzer and key. Include an explicit missing or ambiguous state in signatures. Store source references separately from sanitized values. Link the contributing evidence to derived facts so explanations can cite both files. Never treat a context digest as evidence.

```java
public record AnalysisInput(String namespace, String key, String digest,
                            List<Origin> origins) {
    public record Origin(UUID repositoryId, String commitSha, String path,
                         int startLine, int endLine) {}
}
// FileAnalyzer default for a capability with no shared inputs
default List<AnalysisInput> inputs(IndexingFileInput file, RepositoryAnalysisContext context) {
    return List.of();
}
```

- [ ] Compare old and new contributions including removed declarations. Recompute conflicts across all surviving sources. Follow reverse dependencies to a fixed point and reread affected files at the target SHA. Recompute signatures from sorted, length-delimited inputs, analyzer versions and source policy. Preserve existing content and technology checks, including the 120-character storage limit.
- [ ] For legacy files, uncertain contribution coverage, collector contract changes or incomplete diffs, force full context reconstruction and bypass the unchanged-file shortcut for affected capabilities. Never assert a configuration-derived relationship without unambiguous evidence. Do not add resolution for unsupported constructs in P0.
- [ ] Add cases for missing→present, conflicting profiles, key removal, table rename, shared declarations, topic cluster change, unchanged unrelated code, AsyncAPI companion deletion and an unsupported repository. Compare normalized identities, attributes, relations and paths/ranges. Unchanged inputs may cite their original immutable SHA after verifying identical content at B. Changed joint claims must point to the contributing revisions.
- [ ] Rerun both tests and `./mvnw -Dtest=AnalyzerPipelineTest,SingleIndexingWorkerTest test`. Commit with `fix: invalidate analysis derived from changed repository context`.

### Task B4 · Keep non-production fixtures and incomplete diffs out of published facts

**Files** Modify `J/source/application/{SourceChangeDataService,port/in/SourceChangeDataPort,port/out/SourceRepositoryClient}.java`, `J/source/infrastructure/{gitea/RestClientGiteaClient,github/RestClientGitHubClient,gitlab/RestClientGitLabClient}.java`, `J/indexing/application/{IndexingFileFilter,SingleIndexingWorker}.java` and `README.md`. Create `J/indexing/application/port/out/SourceScopeClassifier.java`, `J/analysis/java/JavaSourceScopeClassifier.java` and `T/analysis/java/JavaSourceScopeClassifierTest.java`. Extend `T/indexing/application/SingleIndexingWorkerTest.java`.

**Interfaces** `SourceScopeClassifier.classify(String path)` returns a declared source role. `SourceRepositoryClient.compareWithCoverage(RepositoryCoordinates repository, String beforeSha, String afterSha)` returns a list of changes plus a completeness flag. A provider unable to establish completeness requests snapshot processing.

- [ ] Test identical mappings under main and test paths, a test configuration with a conflicting property, a production class named Test and an unknown layout. Run `./mvnw -Dtest=JavaSourceScopeClassifierTest,SingleIndexingWorkerTest test`. Expect test facts currently included.

```java
var policy = new JavaSourceScopeClassifier();
assertThat(policy.classify("module/src/test/java/A.java")).isEqualTo(SourceRole.TEST);
assertThat(policy.classify("src/main/java/Test.java")).isEqualTo(SourceRole.PRODUCTION);
assertThat(policy.classify("unknown/A.java")).isEqualTo(SourceRole.UNKNOWN);
```

- [ ] Define `SourceRole` inside the classifier port with PRODUCTION, TEST, GENERATED, EXAMPLE and UNKNOWN. Declare conventional Java build paths only in the adapter. Retain existing behavior for unknown layouts, allow explicit path overrides and show uncertain coverage. Apply the same policy before context collection, analysis and chunking for both job types. Exclude classified test, example and generated inputs by default. Retire formerly included files on policy refresh.
- [ ] Split comparison metadata from target reads so exclusions apply before downloading content. Treat truncation, incomplete pagination or an unverifiable predecessor as reasons to load the complete pinned snapshot. Reject incomplete snapshots without retiring paths. Keep deletion and rename metadata even for excluded destinations.

```java
record Comparison(List<SourceFileChange> changes, boolean complete) {}
default Comparison compareWithCoverage(RepositoryCoordinates repository, String beforeSha, String afterSha) {
    return new Comparison(compare(repository, beforeSha, afterSha), false);
}
```

- [ ] Verify bounded fallback, duplicate delivery, late event, force push, excluded rename and zero reads of excluded content. Document the coverage policy and new failure semantics. Repeat the unit command and `./mvnw -Dtest=JdbcIncrementalParityIT,JdbcIndexPublicationIT test`. Commit with `fix: reconcile incomplete changes and classify source scopes`.
