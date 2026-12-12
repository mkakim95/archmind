# Operating ArchMind

## Metrics and pilot alerts

Scrape `/archmind/actuator/prometheus` with operator authentication. Keep the endpoint inside the isolated pilot. A dedicated scheduler reads one database snapshot every 30 seconds by default. Set `archmind.operations.sample-interval` to change the delay. A scrape reads cached values only. Until the first successful sample the database gauges are `NaN` and sample age is infinite. A failed refresh preserves the previous sample and its timestamp.

Check sample freshness before acting on a gauge. These are starting points for the pilot, assuming a 15-second scrape interval and a 30-second sample interval.

| Signal | Suggested alert and response |
| --- | --- |
| Missing data | Alert if `archmind_operations_sample_age_seconds > 120` or the scrape target stays down for two minutes. Check database connectivity, migrations and the sampling scheduler. |
| Waiting work | Alert when `archmind_index_queue_oldest_seconds > 300`. Compare `archmind_index_queue_depth` with the number of waiting services. These gauges include only jobs eligible to start now and measure wait from availability. A future retry or a blocked successor is excluded. |
| Expired claim | Investigate `archmind_index_leases_expired > 0` across two distinct successful samples. Confirm that `archmind_operations_sample_timestamp_seconds` advanced between readings. Check whether the worker reclaimed the job. |
| Failed projection | Alert when `archmind_projection_failed > 0`. Inspect the current publication and its projection in Operations. A failed older generation is excluded. |
| Vector coverage | Investigate persistent growth in `archmind_vector_backlog` only when `archmind_vector_enabled == 1`. Backlog includes missing, pending and failed vectors for active chunks under the configured model. |
| Branch checks | Investigate sustained growth in `archmind_head_unavailable` when checks are enabled. Missing, in-progress, overdue, failed or mismatched observations leave the branch head unknown. |

The following Prometheus histogram names omit the `_bucket`, `_sum` and `_count` suffixes. Outcome labels are bounded. No service IDs, repository paths, commit hashes or error messages are labels.

| Histogram | Interval |
| --- | --- |
| `archmind_index_attempt_seconds` | Current claim to attempt finish, by `result`. A reclaimed or retried job uses the new claim time. |
| `archmind_index_publication_seconds` | Job acceptance to successful publication, including queueing and automatic retries. A newly accepted same-SHA refresh starts a new interval. |
| `archmind_projection_ready_seconds` | Publication to first ready projection for that revision. Later peer-only recomputations are excluded. |
| `archmind_projection_attempt_seconds` | Reconciliation claim to finish, by `result`. |
| `archmind_source_request_seconds` | HTTP exchange duration by `provider` and `result`. Track throttling with `rate(archmind_source_request_seconds_count{result="throttled"}[5m])`. |

The counter `archmind_vector_work_total` reports committed vector transitions by `result`. Transactional outcomes are recorded after commit. Job acceptance is the earliest retained timestamp for indexing latency. Git author and commit dates cannot establish push receipt. For end-to-end p95, time each accepted job through readiness of its own publication and calculate the percentile over those measurements. Adding stage percentiles gives an invalid estimate.

## Reading branch status

The Operations page never contacts a provider. The existing reconciliation scheduler
requires both `ARCHMIND_DISCOVERY_ENABLED=true` and
`ARCHMIND_DISCOVERY_RECONCILIATION_ENABLED=true`. Leave these off in offline drills.
Enabling reconciliation permits provider reads **and** queue admission. Check pilot
scope and credentials first. The default interval is 15 minutes with jitter.

A current head means the last valid observation matched the published SHA.
A matching queued tip shows the service catching up. A different observed head
indicates drift only when the comparison is still supported by the check time
and binding. A newer conflicting publication or pending tip can invalidate that
comparison before the next scheduled check. The aggregate unavailable-check
gauge measures check availability without traversing pending chains. Use the
page to inspect individual comparisons. An old commit alone does not imply lag.

## Single-worker baseline

Run the following opt-in test three times, each time supplying
`FACT_TEST_DB_URL`, `FACT_TEST_DB_USER` and `FACT_TEST_DB_PASSWORD` for a
**new, empty, disposable** database. It commits jobs and leaves the sample
available for inspection.

```sh
ARCHMIND_RUN_BASELINE=true ./mvnw -Dskip.installnodenpm -Dskip.npm -Dtest=JdbcOperationsBaselineIT test
```

Each run queues 100 synthetic GitHub repositories with one listener file each,
then changes one topic per repository. The source adapter is mocked, embeddings
are off and workers are invoked serially without scheduler sleeps. The test
checks first-attempt completion and readiness for the intended SHA. It samples
structured lookup after each publication and calculates nearest-rank p95 from
100 observations per phase. Ready time starts just before admission and includes
the queue, projection and readiness query. Heap is the largest sampled JVM heap
usage in the phase. Pool wait is Hikari connection acquisition time, cumulative
within each run. It excludes SQL execution time.

Local results on 2026-12-12 used Corretto 21.0.13.1, PostgreSQL 18.3 and
pgvector 0.8.5 on Apple silicon. Each phase drained the projection queue,
including superseded generations, between indexing jobs.

| Run | Phase | Ready p95 (ms) | Search p95 (ms) | Heap (MiB) | Pool wait mean / max (ms) |
| --- | --- | ---: | ---: | ---: | ---: |
| 1 | Full | 4111.08 | 61.39 | 96 | 0.0005 / 1 |
| 1 | Incremental | 6228.78 | 68.39 | 100 | 0.0003 / 1 |
| 2 | Full | 4112.31 | 61.02 | 116 | 0.0005 / 1 |
| 2 | Incremental | 6055.08 | 67.08 | 116 | 0.0003 / 1 |
| 3 | Full | 4156.33 | 61.67 | 108 | 0.0010 / 1 |
| 3 | Incremental | 5534.83 | 49.32 | 109 | 0.0006 / 1 |

All 600 indexing jobs completed on the first attempt and all services reached
the intended ready revision. In this fixture, search stayed below the one-second
p95 target and incremental readiness below five minutes. Real source latency,
repository size and polling delays remain unmeasured. Keep concurrency at one
until a representative pilot confirms capacity.

## Choose a recovery action

Open **Operations** (`/#/operations`) in the isolated operator installation.
Each page is a separate sample of active services. Check **As of** first.
If the page is stale or automatic updates stopped, refresh before acting.
Select the service name to inspect recent jobs and use its existing controls.
A failed attempt for commit B can leave A published. A later publication of
A can also have a different generation. Record both SHA and generation.

| Observation | Action and verification |
| --- | --- |
| No publication | Check for an active job or queued retry first. If idle, verify repository and branch access, then request the initial full index. |
| Head unknown | Verify the branch check schedule, repository binding, credentials and provider availability. Respect provider throttling and wait for a recent successful check. The page reads stored observations only. |
| Head differs or update pending | If the observed tip is queued, monitor its progress. Otherwise inspect delivery and reconciliation. After missed updates, request a full index at the current head if reconciliation cannot close the gap. |
| Waiting or blocked | Compare the oldest wait, retry time and active heartbeat in the sample with recent jobs. These can belong to different jobs. Resolve the predecessor first. Leave a transient failure in place through its scheduled retry. |
| Expired lease | Check worker and database health. Restore a single worker and allow automatic reclaim. Confirm a new heartbeat or terminal result. If expiry persists across samples, inspect worker logs before admitting more work. |
| Latest attempt failed | Review the failure in the service job history. Fix source access, invalid inputs or analyzer errors before requesting a full reindex. Verify the intended head, successful publication and generation change. A request receipt alone does not establish publication. |
| Projection incomplete | Pending reconciliation can lag publication. Check worker health and failure logs. Rebuild source when the projection reports `REINDEX_REQUIRED`. Confirm `READY` for the exact published revision and current contract before relying on cross-service results. |
| Embeddings disabled, pending or failed | Leave disabled work dormant. Monitor pending coverage, including eligible chunks without a queue row. For failures, restore model access and select **Retry failed embeddings**. Verify failed counts fall and ready coverage rises without changing the publication or projection. |

Recheck a structured lookup and its immutable citations after recovery. A branch
comparison says nothing about the deployed version. Do not edit publication
markers, projection frontiers, leases or queue rows by hand.

## Rehearse a backup restore

1. Use a disposable pilot with a saved citation, a known publication and
   pending work. Stop ingress, schedulers and workers before recording the
   reference state. Keep the matching application image, Flyway version,
   PostgreSQL and pgvector versions with the backup. Record the backup time.
2. On an isolated PostgreSQL instance with matching extensions, restore a copy
   into a new empty database. Keep application processes disconnected and
   block network access to real providers and model endpoints. For a custom
   format archive, use a dedicated restore role and a disposable target.

   ```sh
   pg_restore --exit-on-error --single-transaction --dbname="$DRILL_DB_URL" "$BACKUP_COPY"
   ```

3. Before connecting any worker, compare the restored state with the reference
   in a read-only transaction. Check enabled and disabled `access_principal`
   rows, `administrator_grant`, `group_grant`, database privileges and audit
   history. Stop on unexpected access. Discovery grants cover discovery only.
4. Compare service bindings, publication SHAs and generations, including
   active services without publications. Check `published_service_revision`
   against the catalog. Follow a saved `chat_message_evidence` link to
   `evidence` and verify repository, immutable SHA, path and line range against
   the pinned fixture. Historical citations may reference retired evidence.
   Confirm it stays out of `active_evidence`.
5. Check each ready `architecture_projection_frontier` against the exact
   published commit, publication generation and `architecture_projection_contract`.
   Compare pending, running, retryable and failed work in `indexing_job`,
   `architecture_reconciliation_job` and `chunk_embedding`, including retry
   times and outstanding leases. Record overdue branch checks. Stop on any
   unexplained difference and repeat from a verified backup.
6. Only after these checks pass, start one matching instance against the copy
   with isolated fixture endpoints. Observe reclaim and retry, then verify
   final SHAs, generations, projection readiness, citations and vector coverage.
   Record elapsed restore time, recovery point and discrepancies. Shut down
   the drill and dispose of the copy under the pilot retention policy.

### Local rehearsal on 2026-12-12

A PostgreSQL 18.3 custom-format backup of the synthetic 100-service trial
restored into an empty database on the same local cluster in 0.12 seconds.
Before application startup, row counts and sorted row digests for every public
table and the database table grants matched the source. The comparison included
the discovery grants, 100 current ready projections, 200 completed indexing jobs
and one accepted job. A saved citation still resolved to the original repository,
SHA, file and lines 1–6 and remained outside active evidence.

With workers delayed, the restored application reported one eligible job and
100 unavailable branch checks. Both the operations API and Prometheus returned
HTTP 401 anonymously and served data with a local operator session. The drill
stopped before replaying the pending job. Reclaim and rollback were exercised
separately by the database tests. This small same-host restore does not establish
a recovery time for a pilot installation.
