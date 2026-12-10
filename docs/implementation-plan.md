# ArchMind implementation plan

> Historical implementation plan. For the current unit-only test policy,
> build command, and database baseline, see the [README](../README.md).
> The database, browser, and CI release checks proposed here are not part of
> the current build.

## Repository assessment

The target `/Users/merey610/IdeaProjects/7Gen` is a directory containing sibling
services. It does not contain an ArchMind repository, so ArchMind will be created
as the isolated repository `/Users/merey610/IdeaProjects/7Gen/archmind`.

ArchMind will remain a modular monolith:

- one Git repository;
- one Spring Boot application and executable JAR;
- one Vue production bundle embedded in that JAR;
- one Docker image and one application process;
- PostgreSQL with pgvector as the only datastore.

No repository conventions exist to preserve because the ArchMind repository is
new. The implementation therefore follows the package, layout, and sequencing
specified in the implementation-step documents.

## Build and layout decisions

- Keep the Maven Wrapper and `pom.xml` at the repository root so the documented
  clean-checkout command is `./mvnw verify`.
- Keep Java sources, resources, and tests below `backend/`; the root Maven build
  points at those directories and still produces one executable artifact.
- Generate the `frontend/` foundation from the official Vue scaffold with
  TypeScript and Vue Router. Maven installs pinned Node/npm versions locally,
  runs `npm ci`, and copies the Vite production output into the executable JAR.
- Use Spring Boot 4.1.0, Spring AI 2.0.0 dependency management, Java 21, Maven
  Wrapper 3.3.4, and Lombok 1.18.46.
- Use Spring JDBC behind knowledge-owned ports. JDBC row and parameter mapping
  stays in the knowledge persistence adapter and does not cross module
  boundaries.
- Use UUID primary keys, UTC timestamps, constrained status/type strings,
  JSONB type-specific attributes, and PostgreSQL full-text search.
- Enable the pgvector extension in the first migration, but deliberately defer
  the embedding vector dimension, vector column, and ANN index until step 7.

## Ordered delivery sequence

| Step | Outcome | Status for this task |
| --- | --- | --- |
| 0 | Establish the single-application foundation | Implemented |
| 1 | Create the PostgreSQL knowledge storage | Implemented |
| 2 | Deliver the service catalog | Implemented |
| 3 | Integrate GitLab changes | Implemented |
| 4 | Build incremental indexing | Implemented |
| 5 | Analyze Java REST communications | Implemented |
| 6 | Analyze events, data access, and configuration | Implemented |
| 7 | Deliver hybrid retrieval | Implemented |
| 8 | Build evidence-grounded chat | Implemented |
| 9 | Generate verified Mermaid diagrams | Implemented |
| 10 | Complete the Vue interface | Implemented |
| 11 | Verify and release the MVP | Implemented; repository gate green, internal live acceptance pending |

## Step 0 — application foundation

1. Initialize the repository and required top-level structure.
2. Add a reproducible Java 21 Maven build and wrapper with pinned dependency and
   build-plugin versions.
3. Create the Spring Boot application and in-process package boundaries under
   `kz.kazdream.archmind`.
4. Add PostgreSQL, Flyway, pgvector migration, and provider-neutral Spring AI
   seams with environment-driven configuration.
5. Add the minimal Vue/TypeScript/Router shell and integrate its production
   build into Maven.
6. Use hash-based client routing so packaged routes remain reachable without a
   server-side fallback, then add a single-image multi-stage Dockerfile, ignore
   rules, and build/run documentation.

## Step 1 — knowledge storage

1. Add versioned migrations for services, repositories, branches, commits,
   files, jobs, architecture nodes and relations, evidence, chunks, embedding
   lifecycle metadata, and chat history.
2. Add stable/natural keys, type/status checks, source-aware foreign keys and
   deletion rules, and indexes for operational, provenance, and text queries.
3. Add knowledge-domain values and persistence ports, with JDBC adapters and
   mapping tests that do not expose persistence rows.
4. Add PostgreSQL/pgvector integration tests for migrations, type coverage,
   uniqueness, multi-evidence deletion behavior, text search, and embedding
   lifecycle transitions.

## Step 2 — service catalog

1. Add a Java/Spring Boot catalog aggregate with deterministic normalization
   for service names, repository URLs, GitLab project IDs, and branch refs.
2. Persist catalog ownership over the Step 1 service, repository, and branch
   records; retire prior branch configuration without rewriting indexed history.
3. Expose create, list, detail, update, activation, and indexing-status HTTP
   contracts with stable validation, conflict, and not-found responses.
4. Keep indexing results outside catalog edit commands. Provide in-process
   lookup and status-update ports plus contracts for later GitLab validation and
   manual full reindex execution.
5. Test domain invariants and API responses independently, with PostgreSQL
   integration coverage for uniqueness, rollback, branch history, activation,
   lookup, and indexing status reads.

## Step 3 — GitLab changes

1. Add an external-configuration-only GitLab REST client with bounded Java HTTP
   connection/read timeouts and explicit permanent versus retryable failures.
2. Validate catalog project, clone URL identity, and indexed branch before new
   or changed source configuration is persisted.
3. Authenticate push hooks with a narrow constant-time header check before JSON
   parsing, normalize the project/branch/commit delivery, and acknowledge
   unknown, inactive, and wrong-branch pushes without publishing work.
4. Publish stable project/branch/target-commit identities through an in-process
   port that Step 4 can replace with idempotent scheduling.
5. Load target commit metadata, paginated compare or new-branch commit diffs,
   and target content while preserving add/modify/delete/rename semantics and
   avoiding content reads for deleted files.
6. Generate registered-project evidence links pinned to a full commit SHA,
   encoded repository path, and optional GitLab line range.
7. Cover webhook authentication and redaction, payload normalization, catalog
   resolution, client failures/timeouts/pagination, content-read behavior, and
   source links with synthetic GitLab responses.

## Step 4 — incremental indexing

1. Persist commit-keyed jobs with accepted, running, embedding-pending,
   completed, retryable, and failed states plus durable counts, sanitized
   failures, claims, heartbeats, and retry availability.
2. Replace the GitLab event sink with idempotent scheduling and execute jobs in
   one guarded in-process worker that reclaims only stale running leases.
3. Compose versioned file analyzers behind a stable contract and install a
   baseline source chunker so later architecture analyzers can add facts,
   evidence, relations, and chunks without changing orchestration.
4. Apply only webhook diff entries for incremental jobs, including old-path
   cleanup for deletes and renames; reserve pinned repository-tree enumeration
   for manual full reindex reconciliation.
5. Skip matching content-hash/analyzer-version pairs, but reprocess unchanged
   bytes after analyzer upgrades.
6. Replace each file's knowledge transactionally, retain facts with evidence
   from other files, remove unsupported facts, cascade removed embeddings, and
   create `PENDING` embedding work for new chunks.
7. Stop successful analysis at `EMBEDDING_PENDING`, exclude non-ready chunks
   from retrieval, and expose the in-process completion port used by Step 7
   before the catalog's last successful commit can advance.
8. Expose manual reindex and current/recent job status APIs, structured
   identifier-only logs, and unit/PostgreSQL integration coverage for diff
   semantics, retries, idempotency, leases, and replacement cleanup.

## Step 5 — Java REST communications

1. Parse Java with JavaParser and combine Spring controller mappings with exact
   request/response types and evidence.
2. Extract OpenFeign, WebClient, and RestTemplate observations while preserving
   dynamic or unsupported targets as unverified code symbols.
3. Ingest OpenAPI/Swagger declarations and keep declaration/code evidence and
   conflicts distinct.
4. Resolve `CALLS_HTTP` only through exact active-catalog service and endpoint
   matches.

## Step 6 — events, data access, and configuration

1. Extract Spring Kafka and Kafka-client producers plus `@KafkaListener`
   consumers, normalized topics/events, groups, call sites, and verified
   produce/consume relations.
2. Extract explicit JPA table mappings, repository CRUD ownership, native SQL,
   Spring JDBC calls, and reliable PostgreSQL/ClickHouse table relations.
3. Build job-scoped and persisted non-secret analysis context from Spring
   YAML/properties, environment references, configuration-properties bindings,
   and optional existing Kubernetes ConfigMaps.
4. Redact secret-like values, ignore Kubernetes Secret documents, avoid reading
   process environment values, and omit configuration files from raw source
   chunks.
5. Keep dynamic topics, runtime JPA naming, formatted table names, and
   ambiguous configuration visible as reduced-confidence observations without
   verified relations.

## Step 7 — hybrid retrieval

1. Pin the MVP to `nomic-embed-text:v1.5`/version `1.5.0`, 768 dimensions,
   cosine distance, and a company-managed OpenAI-compatible endpoint. Source
   content is classified `COMPANY_NETWORK_ONLY`; provider execution is disabled
   until an internal deployment is configured explicitly.
2. Add the dimension-specific pgvector column, lifecycle constraints, leased
   work metadata, and partial HNSW cosine index. Retire placeholder-model work
   and reject incompatible active model metadata or vector dimensions.
3. Chunk source into bounded overlapping line windows, preserve exact source
   provenance in PostgreSQL, and reuse READY vectors only for exact
   content/parser/chunker identities during file replacement.
4. Claim pending work with `SKIP LOCKED` and leases, embed bounded batches,
   classify transient/permanent failures, retry without duplicate rows, and
   complete jobs only after every current chunk is durably READY.
5. Query supported relations, full-text chunks, and pgvector neighbors through
   database-enforced active-service filters. Hydrate file/line/commit evidence,
   fuse scores deterministically, deduplicate chunks, and cap context size.
6. Recognize supported exact consumer, producer, table, and API questions and
   answer them through structured relations without invoking an LLM.

## Step 8 — evidence-grounded chat

1. Validate non-empty questions and one-to-fifty active catalog service IDs,
   then enforce the same selection in the retrieval request.
2. Format supported exact relation questions directly from PostgreSQL-backed
   results; refuse with the fixed insufficient-data sentence when active,
   confidence-qualified evidence is unavailable.
3. Pass bounded facts, chunks, relation descriptors, retrieval scores, evidence
   confidence, and immutable source identifiers to a company-approved Spring AI
   `ChatModel` deployment only when chat is explicitly enabled.
4. Require schema-bound claim output. Validate every evidence ID and exact
   relation ID/type/source/target tuple before rendering; discard unsupported
   claims and never render unconstrained top-level prose.
5. Return repository, path, line range, commit SHA, analyzer, confidence, and a
   commit-pinned GitLab URL for every cited source.
6. Persist multi-service sessions, per-turn selections, direct/LLM response
   mode, answer/refusal status, messages, and evidence references in PostgreSQL.
7. Apply provider timeouts and bounded retries, and surface deployment failures
   as a distinct service-unavailable API error without fabricating an answer.

## Step 9 — verified Mermaid diagrams

1. Query only supported `EXPOSES_API`, `CALLS_HTTP`, `PRODUCES_EVENT`,
   `CONSUMES_EVENT`, `READS_TABLE`, and `WRITES_TABLE` relations whose active
   evidence meets the configured confidence threshold and whose endpoints are
   inside the selected active, successfully indexed service set.
2. Build REST, Kafka, data-access, and combined projections with stable node,
   relation, service-scope, and evidence identifiers. Preserve every distinct
   evidence source attached to a displayed edge.
3. Validate optional model/client node and edge selections against the verified
   projection and fail closed on unknown, out-of-type, or inconsistent IDs.
4. Apply deterministic node/edge limits, retain only incident nodes, escape
   labels into a non-executable Mermaid subset, and serialize in stable order.
5. Return edge-addressable evidence with commit-pinned GitLab URLs, integrate an
   optional projection into answered chat responses, and return no diagram when
   no eligible relation exists.
6. Verify special characters, duplicate labels, cycles, every relation type,
   multi-service scope, low-confidence and missing evidence, graph limits,
   malicious selections, and parse/SVG render compatibility with pinned Mermaid.

## Step 10 — complete the Vue interface

1. Add typed catalog, indexing, chat, evidence, and diagram clients with shared
   error handling for validation errors, Problem Details, empty diagram
   responses, and network failures.
2. Deliver multi-service chat with loading and failure states, the fixed
   insufficient-data response, immutable GitLab citations, and optional
   backend-verified Mermaid rendering.
3. Deliver service list, registration, editing, activation, validation, indexing
   status, and manual full-reindex workflows without introducing a state or UI
   framework.
4. Deliver service details with the last indexed commit, bounded live polling,
   recent job history, and verified API, Kafka, table, and HTTP-dependency
   summaries derived from the existing diagram projection.
5. Keep hash routing and the Maven-owned production build so every UI route is
   served from the single Spring Boot executable.
6. Add Vue component/user-flow tests for loading, empty, failure, CRUD/reindex,
   indexing transitions, evidence/refusal behavior, and diagram presence, while
   retaining real Mermaid parser/render fixtures.

## Step 11 — verify and release the MVP

1. Add two deterministic Java/Spring Boot repository fixtures that jointly
   contain Spring MVC and Feign, Kafka production/consumption, JPA, native SQL,
   `JdbcTemplate`, PostgreSQL, ClickHouse, non-secret configuration references,
   and traceable source lines.
2. Exercise the production catalog, manual full-index, webhook, GitLab data,
   analyzer, transactional replacement, embedding, retrieval, grounded chat,
   source-link, history, and diagram components in one PostgreSQL/pgvector
   acceptance scenario. Replace only external GitLab and provider ports with
   deterministic fixtures.
3. Retain actual job UUIDs, commit SHAs, changed-file reads, and database counts
   after both full indexes, add/modify/delete/rename, and duplicate delivery in
   `target/release-verification/mvp-acceptance-evidence.json`.
4. Enforce a durable per-branch successful frontier. Require a full index before
   incremental work on an uninitialized branch, serialize retries and later
   commits, supersede obsolete queued work during full reconciliation, and keep
   stale jobs from regressing the catalog or active knowledge.
5. Verify GitLab, file-read, parser, transient database, embedding/chat provider,
   stale lease/restart, duplicate delivery, and unsupported-claim behavior with
   sanitized failures and no unsuccessful commit advancement.
6. Add a real Playwright browser suite for packaged hash routes, catalog/reindex,
   visible indexing progress/history, evidence links, Mermaid SVG safety, and
   the exact insufficient-data response.
7. Add a zero-skip release gate that requires Docker, runs the clean combined
   suite, verifies the executable JAR and scope policy, validates the corporate
   pipeline/image contract, and can run Playwright against a deployed candidate.
8. Reuse the `clickhouse-migration-service` deployment model: publish the
   ArchMind image to the antifraud Harbor namespace through the shared Java
   pipeline, use the corporate Java 21 images and `JAVA_OPTS`, expose Actuator
   probes/Prometheus below `/archmind`, and keep deployment manifests outside
   this repository.
9. Document registration, initial/manual indexing, GitLab webhook setup,
   failure recovery, analyzer/provider limits, all 14 definition-of-done checks,
   retained evidence, and the final production-approval record in `README.md`
   and `docs/mvp-verification.md`.

## Explicitly deferred decisions and behavior

- the company-approved concrete chat provider/deployment and its external
  credentials; the chat path remains disabled until those values and a Spring
  AI `ChatModel` bean are supplied;
- the identities of the two approved non-production GitLab repositories and the
  production deployment environment; deterministic fixtures are the automated
  release proof until those owner decisions are recorded;
- Spring Security, microservices, a separate frontend deployment, Neo4j,
  another vector database, Kubernetes files, or unrelated infrastructure.
