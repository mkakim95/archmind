# ArchMind MVP verification

This document is the release contract for the single-instance, company-internal
ArchMind MVP. Repository verification can run outside the corporate network,
but deployment, corporate GitLab access, webhook setup, and live acceptance are
performed only by an authorized operator or CI runner inside that network. A
release is acceptable only when the automated checks below run from a clean
checkout with Docker available, no Java test is skipped, the shared corporate
pipeline publishes the immutable Harbor image, and the browser smoke passes
against the deployed candidate. HTTP evidence cannot by itself prove which
image or process serves a URL, so the pipeline digest remains part of the
acceptance record.

The deterministic fixtures prove the product without using company source or
credentials. Internal rollout still requires the owner to name two approved
corporate GitLab projects, the internal host, and approved internal chat and
embedding providers.

## Isolated example repositories

The joined acceptance test materializes two small Java/Spring Boot examples
from `backend/src/test/resources/acceptance`. These names and business literals
exist only in fixtures and assertions. Production analyzers, linking,
retrieval, chat, diagrams, and UI behavior must remain repository-, language-,
framework-, and business-domain agnostic.

| Fixture | GitLab project | Branch | Baseline commit | Coverage |
| --- | ---: | --- | --- | --- |
| `source-service` | `4101` | `main` | `1111111111111111111111111111111111111111` | MVC controller, Kafka producer, JPA, native SQL, `JdbcTemplate`, PostgreSQL, ClickHouse, and secret-bearing configuration references |
| `reporting-service` | `4102` | `main` | `2222222222222222222222222222222222222222` | MVC controller, Feign call to a source service, Kafka consumer, JPA, SQL/JDBC, PostgreSQL, and configuration references |

The reporting incremental commit is
`3333333333333333333333333333333333333333`. It contains exactly one `ADDED`,
one `MODIFIED`, one `DELETED`, and one `RENAMED` path. The expected job progress
is four total files, three processed files, one deleted file, and zero skipped
or failed files. Only the three target files that require content may be read
from GitLab. Replaying the same push must retain the same durable job and leave
all database counts unchanged.

The baseline has 11 active files and nine source chunks. Configuration files
contribute only redacted analysis context and never raw searchable chunks. Each
active chunk must have one READY 768-dimensional `nomic-embed-text:v1.5`
embedding before its job can complete.

Both examples declare the same explicit Kafka broker endpoint. Their JDBC URLs
resolve to the same database namespace, while all SQL used for a confirmed
cross-repository data interaction qualifies the schema explicitly. Three
independent successor snapshots modify only one of topic, endpoint, or
qualified table. Every successor scenario starts from the baseline; snapshot
directory names are test infrastructure and never resolver input.

## Definition-of-done evidence

| # | Definition of done | Executable evidence |
| ---: | --- | --- |
| 1 | One Spring Boot application | `ReleaseArtifactContractTest` proves there is one `@SpringBootApplication`, validates one `/app.jar` entrypoint, and checks the shared GitLab/Harbor pipeline contract. |
| 2 | Vue and Spring Boot delivered together | Maven embeds `static/index.html` and compiled assets in `target/archmind.jar`; the Playwright suite loads every hash route from the packaged application URL. |
| 3 | Two Java repositories can be registered | `MvpReleaseAcceptanceTest.verifiesTwoRepositoriesFullAndIncrementalIndexingRetrievalChatAndDiagrams`. |
| 4 | GitLab changes trigger incremental indexing | The same acceptance test sends a normalized Push Hook through the production webhook use case and observes the durable incremental job. |
| 5 | Only changed files are reprocessed | The acceptance test checks the exact four-file progress, the three commit-pinned reads, old-path retirement, embedding delta, and an unchanged file that remains pinned to the baseline commit. |
| 6 | REST, Kafka, and database facts are stored and linked | Analyzer-owned storage retains inbound API, event, and data-access facts. Cross-service HTTP, Kafka, and database edges exist only as confirmed `service_resource_interaction` rows with required provenance roles; analyzer-generated `CALLS_HTTP` is forbidden. |
| 7 | Every fact has source evidence | SQL invariants require zero active nodes, relations, or chunks without active evidence and validate commit, path, line, analyzer, and confidence fields. |
| 8 | Embeddings are stored in pgvector | The acceptance snapshot requires READY vectors for every active chunk and checks `vector_dims(...) = 768`; `KnowledgeStorageIntegrationTest` also verifies the schema/model contract. |
| 9 | Users can select services and ask questions | The acceptance test exercises single- and multi-service commands; Playwright drives the packaged chat screen. |
| 10 | Answers contain evidence and GitLab links | Every acceptance citation is checked against its stored SHA/path/lines and immutable `/-/blob/{sha}/...` URL; Playwright opens the rendered exact-source link contract. |
| 11 | Unsupported answers are rejected | Empty/scoped-out data and a deliberately invented model claim return exactly `Недостаточно данных для подтверждённого ответа.` with no evidence or diagram. |
| 12 | Mermaid uses verified relations | REST and flow diagrams use the active interaction projection; legacy single-service Kafka/data diagrams continue to use supported relations. Every edge UUID and evidence UUID is compared with its owning active relation or interaction support rows. Chat and Mermaid must use the same ordered interaction IDs. |
| 13 | Manual reindexing is available | Both fixtures enter through `ManualFullReindexPort`; the packaged catalog browser flow exercises the reindex action and status transition. |
| 14 | Indexing status is visible | Durable progress/status is asserted in the acceptance test; Playwright renders active progress, counts, recent jobs, and terminal/refusal UI. |

## Functional scenario and retained receipt

`MvpReleaseAcceptanceTest` uses production catalog, GitLab normalization,
indexing, analyzer, persistence, embedding lifecycle, retrieval, chat history,
grounding, source-link, and diagram components. Only the external GitLab,
embedding-provider, and chat-provider ports use deterministic test doubles.

After a successful run it writes:

```text
target/release-verification/mvp-acceptance-evidence.json
```

The JSON contains the run time, fixture project/branch/commit identities, actual
full and incremental job UUIDs, node/relation/evidence/chunk/embedding snapshots
after the two full indexes, after the incremental commit, and after duplicate
delivery, plus the changed-file and evidence/diagram checks. Surefire XML is the
test-level receipt; the immutable image digest is retained by the corporate
GitLab/Harbor pipeline.

## Verification receipt policy

The 2026-07-22 receipt predates the cross-service projection and is historical,
not release evidence for V10/V11. Exact node, relation, interaction, and
evidence counts must be regenerated from the current acceptance run; copying
the old `CALLS_HTTP` snapshot would certify the removed read model.

The current gate must prove all eleven migrations on a fresh PostgreSQL 18 +
pgvector database, zero skipped Java tests, the Vue unit/render suite, the
embedded production bundle, and all projection invariants. Its generated JSON
is the only accepted count snapshot. The baseline file/chunk contract remains
11 active files and nine source chunks; successor snapshots are applied one at
a time and are not counted as simultaneous repositories.

No repository-only receipt approves an internal launch or proves access to
company systems. Internal acceptance remains pending until the release owner
runs the live gate in the corporate network and records approved repositories,
approved embedding/chat providers, the internal host, the immutable image
digest, and the accountable owners below.

## Projection availability and strict matching

An empty projection-backed result is authoritative only when every selected
service frontier aggregates to `READY`. `REINDEX_REQUIRED`, `FAILED`,
`NOT_BUILT`, and `PENDING` are returned as availability, and the UI renders an
unavailable/updating state instead of an empty dependency fact. Selecting fewer
than two services produces `SELECTION_TOO_NARROW` for a flow request.

The current capability adapters intentionally prefer false negatives:

- Kafka requires an explicit port on every unambiguous bootstrap endpoint;
  conflicting multi-profile values produce no confirmed namespace.
- JDBC may normalize a driver-defined default port, but credentials and secret
  query parameters are excluded from stored values and namespace input.
- An unqualified table name has unknown runtime `search_path` and is at most
  `PROBABLE`; it is never rewritten to `public`, `application`, or another
  guessed schema.
- Semantic retrieval may select a starting vertex but never invents an edge.

Repositories without one or all current capabilities still complete with an
empty `READY` projection. Unsupported files and dynamic/ambiguous observations
produce no confirmed interaction.

## Failure and recovery matrix

| Failure | Expected result | Automated evidence |
| --- | --- | --- |
| GitLab unavailable/rate limited | RETRYABLE with a sanitized class plus a redacted failure detail, unchanged successful commit | `MvpReleaseAcceptanceTest.reportsUnavailableGitLabWithRedactedProviderDetailAndWithoutAdvancingSuccess` and `SingleIndexingWorkerTest.classifiesRetryableAndPermanentSourceFailuresAndRedactsProviderCredentials` |
| Failed commit-pinned file read | FAILED with `GITLAB_FILE_NOT_FOUND`; no provider detail | `SingleIndexingWorkerTest.classifiesRetryableAndPermanentSourceFailuresAndRedactsProviderCredentials` |
| Parser failure | FAILED with only the exception class; partial file replacement rolls back; successful commit does not advance | `MvpReleaseAcceptanceTest.keepsProviderAndParserFailuresTruthfulSanitizedAndBehindTheSuccessfulCommit` |
| Transient database operation failure | RETRYABLE with `RETRYABLE_DATABASE_FAILURE`; connection details are omitted | `SingleIndexingWorkerTest.retriesTransientDatabaseFailuresWithoutPersistingConnectionDetails` |
| Embedding provider timeout | Work is released with a bounded retry; job remains `EMBEDDING_PENDING`; completion occurs once every vector is READY | `MvpReleaseAcceptanceTest.keepsProviderAndParserFailuresTruthfulSanitizedAndBehindTheSuccessfulCommit` and `EmbeddingBatchWorkerTest` |
| Chat provider timeout/malformed response | `503 CHAT_PROVIDER_FAILURE`; retries are bounded to transient failures and no fabricated assistant answer is persisted | `RuntimeGroundedChatModelTest` and `GroundedChatServiceTest.surfacesProviderFailureWithoutPersistingAFabricatedAssistantAnswer` |
| Restart during analysis | The same stale-leased job UUID is reclaimed, attempt count increases, and replacement stays idempotent | `MvpReleaseAcceptanceTest.recoversTheSameDurableFullJobAfterAStaleWorkerLease` |
| Duplicate/restart after completion | No new job, source read, fact, chunk, or embedding is created | Main MVP acceptance scenario and incremental persistence tests |
| Older retry versus newer commit | Work is serialized at the branch frontier; stale work cannot replace newer active knowledge | Indexing frontier integration tests in the full suite |
| Repository URL, project, or branch reconfiguration | `SOURCE_CHANGE_REQUIRES_DEACTIVATION` rejects a source edit while the service is active, including a concurrent-activation race checked under the catalog transaction lock. An accepted inactive-service change supersedes queued work, rejects active work, retires the old source's active files, evidence, chunks, vectors, and supported knowledge, clears the branch frontier and indexing status, and requires a new full index. URL changes use a new repository identity so immutable historical chat citations retain the original repository URL; branch changes retain the repository identity but retire its old active knowledge. | `ServiceCatalogIntegrationTest.changingRepositoryUrlCreatesANewSourceAndKeepsHistoricalCitationBaseUrl`, `ServiceCatalogIntegrationTest.branchSwitchSupersedesQueuedWorkAndClearsAReactivatedFrontier`, `ServiceCatalogIntegrationTest.changingAProjectRetiresAllKnowledgeFromThePreviousRepository`, and `ServiceCatalogIntegrationTest.repositoryLockRejectsASourceChangeIfTheServiceWasConcurrentlyActivated` |

Database unavailability before a claim leaves an accepted job durable because no
transaction can begin. Restore PostgreSQL and let the single worker poll again.
Never edit job, indexed-commit, evidence, or embedding rows by hand.

## V10/V11 rollout

1. Deploy the migrations and capability adapters with
   `ARCHMIND_RETRIEVAL_PATHS_ENABLED=false`.
2. Confirm that previously indexed services report `REINDEX_REQUIRED` and that
   REST/dependency reads expose this state instead of factual empty lists.
3. Run one manual full reindex for every active service. Namespace and HTTP
   call-site attributes do not exist in legacy facts, so reconciliation alone
   is insufficient.
4. Wait until the selected services report projection `READY`, then verify
   direct HTTP facts, REST diagrams, and dependencies.
5. Ask equivalent RU/EN flow questions and confirm that chat citations and
   Mermaid contain the same ordered `relation:<interaction UUID>` step IDs.
6. Enable `ARCHMIND_RETRIEVAL_PATHS_ENABLED=true` only after these checks.

A resolver-set version change with a compatible analysis contract queues a new
reconciliation. An analysis-contract change marks affected frontiers
`REINDEX_REQUIRED`; incompatible derived data is never read. A stale indexing
completion must not alter any catalog frontier field or enqueue reconciliation.

## Mandatory release command

Run this section only from the authorized corporate CI runner or internal host.
It is a handoff command; the implementation process does not deploy the
application or contact corporate GitLab.

Choose one browser path. To use Playwright's bundled Chromium, install it once
and run the gate without a channel override:

```bash
cd frontend
npm run test:e2e:install
cd ..
./scripts/verify-mvp-release.sh
```

Alternatively, use an already-installed Chrome browser without downloading
Chromium:

```bash
PLAYWRIGHT_CHANNEL=chrome ./scripts/verify-mvp-release.sh
```

Docker 20.10 installations that cannot start the current Testcontainers Ryuk
image must disable Ryuk for this run:

```bash
TESTCONTAINERS_RYUK_DISABLED=true \
PLAYWRIGHT_CHANNEL=chrome \
./scripts/verify-mvp-release.sh
```

The gate requires Docker, runs `./mvnw clean verify`, fails if any Surefire test
is skipped, checks the executable JAR and validates the corporate
GitLab/Harbor deployment contract. It does not publish or deploy an image; the
included `pipeline-java.yml` owns those operations. Without
`ARCHMIND_BASE_URL`, repository verification ends after the contract checks.
Set `ARCHMIND_BASE_URL` to the deployed application context to require both the
root page and a JSON-array services response before real-browser tests run:

```bash
ARCHMIND_BASE_URL=https://internal.example.com/archmind \
PLAYWRIGHT_CHANNEL=chrome \
./scripts/verify-mvp-release.sh
```

Live URL mode cannot inspect the target's container or process from HTTP alone.
Record the immutable Harbor digest from the pipeline separately. The two live
HTTP checks are:

```bash
curl --fail --silent --show-error https://internal.example.com/archmind/ >/dev/null
curl --fail --silent --show-error https://internal.example.com/archmind/api/services
```

## Internal acceptance record

Do not replace fixture results with a verbal approval. Copy the generated JSON,
Surefire reports, Playwright report, and the pipeline's image digest into the
organization's release evidence store, then record:

| Field | Required value |
| --- | --- |
| ArchMind Git commit | Full SHA |
| Image | Immutable registry reference and digest |
| Verification time/host | UTC time and controlled runner identity |
| Approved repository 1 | Corporate GitLab project ID, URL, indexed branch, tested commit |
| Approved repository 2 | Corporate GitLab project ID, URL, indexed branch, tested commit |
| Internal runtime | Host/environment and PostgreSQL backup owner |
| Embedding provider | Approved internal endpoint/model owner |
| Chat provider | Approved Settings provider/origin/model owner, credential-key owner, and explicit data-sharing decision, or a direct-answer-only launch decision |
| Result | All tests passed, zero skipped, critical browser/API smoke passed |

Go analysis, Spring Security, Kubernetes artifacts, Neo4j, and alternate vector
stores remain outside the MVP.
