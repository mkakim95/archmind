# Indexing and publication

[Register a service](catalog.md#register-and-index-a-service) ·
[Exclusions](#excluding-files-from-the-index) · [Recovery](#failure-recovery) ·
[Operations](operations.md)

A service can keep serving the last successful commit while a new job runs.
Check **Operations** for the published revision, latest attempt, branch status,
cross-service projection and embedding coverage. Open the service to inspect
progress or cancel work. Queued jobs stop immediately. Running jobs check for
cancellation between files and discard staged changes on cancellation.

## Incremental indexing

The isolated company pilot covers **Gitea and GitLab only**. Keep
`ARCHMIND_INDEXING_WORKERS=1` for the pilot. Each application instance
admits one to four indexing attempts at a time. Independent branches can run
in parallel while jobs on one branch remain ordered. Each API origin has a
separate request budget shared across workers. See the
[capacity measurements and rollback steps](operations.md#parallel-indexing-capacity)
before increasing concurrency.

An incremental job uses a comparison only when the published predecessor and the entire file
delta are verified. A missing base, incomplete pagination, truncation or
uncertain analysis inputs trigger a full pass at the same target SHA. Manual
reindexing pins the provider's current branch head and reconciles missing
webhooks and branch rewrites.

The [GitHub adapter](https://docs.github.com/en/rest/commits/commits#compare-two-commits)
requires the requested merge base and falls back at the 300-file comparison
limit. The [GitLab adapter](https://docs.gitlab.com/api/repositories/#compare-branches-tags-or-commits)
requests a direct comparison and checks for timeout, overflow and omitted
diffs. The [Gitea adapter](https://github.com/go-gitea/gitea/blob/main/routers/api/v1/repo/compare.go)
requires a continuous chain of single-parent commits with file lists.
If a provider cannot supply a complete pinned tree, the attempt fails before
any missing paths can be retired.

A full pass streams the pinned snapshot twice. First it collects context from
paths requested by analyzers. Then it processes eligible files. The prefetch
window bounds concurrent reads. `ARCHMIND_INDEXING_SNAPSHOT_CONTENT_CACHE`
(default `16MB`) limits the text retained between passes. The reader counts
UTF-16 code units using the configured numeric byte value. Set it to `0` to disable
the cache. Changes to shared inputs may require reading unchanged consumers
again at the target SHA. A successful publication retires obsolete paths,
chunks and vectors and keeps facts supported by other active evidence.

## Excluding files from the index

The default exclusions cover common lock files, minified bundles, build
output, vendored dependencies, generated sources and binary assets. Review
these rules if your repository keeps source files under excluded paths.

`archmind.indexing.exclusions` decides what is kept out. Path rules —
`ARCHMIND_INDEXING_EXCLUDED_PATH_PATTERNS` (Ant-style globs, case sensitive) and
`ARCHMIND_INDEXING_EXCLUDED_EXTENSIONS` (suffixes, case insensitive) — are
applied before requesting file bodies. ArchMind skips the content request,
analysis, chunking and storage for excluded paths. Providers may include
patches in their comparison responses. The indexer consumes only the change
metadata. `ARCHMIND_INDEXING_MAX_FILE_SIZE` (default `512KB`, `0` disables)
requires file text, so it applies after download. Each comma-separated
environment variable replaces the entire corresponding list.

Both incremental and full jobs classify paths before requesting individual
file bodies. `TEST`, `EXAMPLE` and `GENERATED` files contribute no context,
facts or chunks. The Java adapter recognizes conventional Maven and Gradle
source sets, including test resources. A class named `Test` under
`src/main/java` is production code. Unrecognized layouts stay eligible as
`UNKNOWN`. The job log reports uncertain coverage for these paths.

Operators can set ordered, repository-relative Ant globs under
`archmind.indexing.exclusions.scope-overrides`. The first match sets the
role. Explicit path, extension and size exclusions still apply. Run a full
reindex after changing policy to reconcile previously indexed files.

### Example configuration for custom source roots

```yaml
archmind:
  indexing:
    exclusions:
      scope-overrides:
        - pattern: "modules/**/checks/**"
          role: TEST
        - pattern: "modules/**/runtime/**"
          role: PRODUCTION
```

A full index reports `excludedFiles` separately from `totalFiles`.
The `contextTotalFiles` and `contextReadFiles` counters show progress
during the first pass before file analysis begins.

## Publication and embedding coverage

The worker stages replacements and deletions under a fresh lease token for
each attempt. After successful analysis it applies the staged changes, updates
the catalog, completes the job and requests architecture reconciliation in
one transaction. A same-SHA refresh also requires a fresh projection.
Structured and lexical queries can use the published evidence while the
embedding worker processes `PENDING` chunks independently. Semantic retrieval uses only `READY` vectors
for the approved model with the current content hash. Unchanged files keep
their original commit and source ranges. Replacing a file retires its old
chunks and rejects late vectors for them.

`GET /api/services/{id}/status` returns `embeddingCoverage` with `enabled`,
`eligible`, `ready`, `pending` and `failed`. The eligible total counts all
active chunks in the service's currently published repository. It is zero
for an empty publication. Missing or mismatched vectors can leave a gap
between that total and the three counts. The service page reports disabled,
catching up, ready, incomplete or no eligible chunks separately from the
source job. Ready requires a matching vector for every eligible chunk.

The embedding contract is fixed to the company-managed
`nomic-embed-text:v1.5` deployment, version `1.5.0`, 768 dimensions, and cosine
distance. Source content is `COMPANY_NETWORK_ONLY`. Calls are disabled by
default. Set `ARCHMIND_EMBEDDING_ENABLED=true` and
`ARCHMIND_EMBEDDING_BASE_URL` only for the approved internal OpenAI-compatible
endpoint. Batch size, retry count/delay, lease, polling, and timeouts have
separate `ARCHMIND_EMBEDDING_*` settings in `application.yml`.

## Failure recovery

Start with **Operations** and the [operator runbook](operations.md) for
monitoring, recovery decisions and the isolated backup restore drill.

Jobs, file replacements, evidence, chunks, and embedding work are durable. On
restart the worker reclaims only an expired lease and replays the same job
idempotently. Work is serialized at the branch's last successful frontier, so
a delayed retry cannot overwrite a newer commit. A manual full index reconciles
the current branch head and supersedes obsolete queued work.

A failed required context parse or changed file makes the attempt incomplete.
The worker records diagnostics and keeps the previous publication intact.
An unsupported file or a valid analysis with zero facts can still succeed.
The `archmind.indexing.file-failure-tolerance` thresholds control how long to
collect diagnostics. Crossing both `ARCHMIND_INDEXING_MIN_FAILED_FILES`
(default `5`) and `ARCHMIND_INDEXING_MAX_FAILED_FILE_RATIO` (default `0.1`)
stops analysis early with `INDEXING_FILE_FAILURE_LIMIT`. Even one permanent
failure below those limits prevents publication.

- `RETRYABLE` means the source or database failure was transient. Restore
  connectivity and leave the job intact for its bounded retry.
- `FAILED` is terminal. Correct the repository, parser, or provider condition,
  then request a manual full index at the current branch head. A job that failed
  on `INDEXING_FILE_FAILURE_LIMIT` names the files in the job log.
- A transient embedding error retries after `ARCHMIND_EMBEDDING_RETRY_DELAY`
  (default `30s`). A permanent error or exhaustion of
  `ARCHMIND_EMBEDDING_MAX_ATTEMPTS` (default `5`) marks only the embedding
  `FAILED`. Restore the endpoint and select **Retry failed embeddings** on
  the service page or send `POST /api/services/{id}/embeddings/retry`.
  This resets attempts, lease, errors and timing only for matching failed
  rows. Repeating the request returns zero until another failure. The job,
  published commit and projection stay unchanged. Disabling the worker
  leaves pending work dormant. Retry currently requires an authenticated
  session and an active service. The pilot lacks a separate service
  maintainer permission for this action.
- During upgrade, stop old writers before starting the new version. Legacy
  partial or failed attempts may have modified live files. ArchMind hides
  uncertain publications and requires a full rebuild before serving them.
  A `LEGACY_REINDEX_REQUIRED` recovery uses the provider's branch head. Source
  lookup retries survive a restart. After a cancelled or terminally failed
  rebuild, request a manual full index.
- During a PostgreSQL outage, restore the same persistent database and restart
  one ArchMind instance. Flyway validates before work resumes.
- A chat timeout returns `CHAT_PROVIDER_FAILURE` without persisting an
  assistant answer. Direct structured answers remain available.

Job APIs and logs expose service, job, branch, commit, counts, attempts,
timestamps, duration and a sanitized failure class. Failed and retryable
jobs include a redacted exception chain and top application stack frames,
capped at 4,000 characters. Redaction replaces URL credentials,
secret-looking parameters, authorization headers, and provider access tokens
with `***`. Set `ARCHMIND_INDEXING_RECORD_FAILURE_DETAIL=false` to store the
failure class alone. Job APIs never include source text or full provider
response bodies.

## Cross-service architecture projection

After publication, a durable reconciliation job runs each registered resolver.
Resolvers declare the node types, relation types, service scope and evidence
they need. The job loads only those inputs. It looks up referenced services
on demand and fetches evidence for matching facts. If a fact disappears or
loses support during that lookup, the interaction stays unconfirmed.

The job publishes the following graph atomically.

```text
SERVICE -> CANONICAL_RESOURCE -> SERVICE
```

Canonical resource kinds and interaction types are open strings. Current
adapters conventionally emit `EVENT_CHANNEL`, `DATA_RESOURCE`, and
`API_ENDPOINT`. Unknown future kinds are persisted and rendered with a generic
fallback. Linking core contains no Java/Spring/Kafka/JDBC types and never
selects behavior from repository or service names.

Every interaction has a deterministic UUID, resolver/version, confidence, and
required evidence roles. Active reads require a `READY` frontier for the exact
catalog commit and resolver/analysis contract, plus active evidence for every
required role. Reconciliation uses a leased `SKIP LOCKED` queue. Computation runs
outside the publish transaction, and commit/generation are rechecked before
replacement. A stale indexing completion cannot roll catalog metadata back or
enqueue obsolete work.

## Knowledge storage

[Flyway migrations](../backend/src/main/resources/db/migration) initialize
PostgreSQL and update the schema. V1 enables `vector` and V33 enables
`pg_trgm`. PostgreSQL stores the catalog, jobs, facts, relations, evidence,
searchable chunks, embeddings, chat history and citations.

Replacing a file retires its evidence and chunks instead of destroying audit
history. Supported views expose only facts with active evidence, so retiring one
source does not hide a fact or relation that still has another source.

The `chunk_embedding` table includes a `vector(768)` column and partial HNSW cosine index,
pins active rows to the approved model/version/distance contract, and adds
leased work metadata for safe retry. PostgreSQL/pgvector remains the only text,
vector, fact, relation, and evidence store.
