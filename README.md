# ArchMind

ArchMind is an internal, evidence-grounded architecture knowledge application.
It is deliberately packaged as one modular monolith: one Git repository, one
Spring Boot process, one executable JAR, one embedded Vue production bundle,
and one application image. PostgreSQL with pgvector is the only datastore.
Corporate GitLab access, webhook configuration, image publication, and runtime
startup are intentionally performed only by the company's authorized operator
or CI runner inside the internal network.

This repository implements implementation steps 0 through 11:

- the Spring Boot 4.1.0 / Java 21 application and Vue 3 foundation;
- the complete provider-neutral PostgreSQL knowledge schema, persistence ports,
  JDBC mappings, and storage integration tests;
- the repository-agnostic service catalog, including transactional repository and
  branch configuration, activation, indexing status reads, and REST APIs;
- authenticated GitLab, GitHub, and Gitea push ingress behind one provider-neutral source
  boundary, catalog-aware change events, validated project/branch access, typed
  commit diffs, commit-pinned file reads, and immutable source links;
- durable, idempotent incremental and manual-full indexing jobs, bounded
  parallel workers with branch leases, atomic file/fact/chunk replacement,
  and pending embedding work.
- AST-based Spring MVC and outbound HTTP analysis, OpenAPI ingestion, and a
  post-index, order-independent cross-service architecture projection.
- evidence-backed Kafka, JPA, JDBC, PostgreSQL, ClickHouse, and secret-safe
  Spring/existing-Kubernetes configuration analysis.
- leased embedding generation, structured/lexical/semantic hybrid retrieval,
  deterministic fusion, confirmed multi-service path search, active-service
  scoping, and bounded context assembly;
- evidence-grounded chat with direct PostgreSQL answers, schema-bound Spring AI
  explanations, fail-closed claim validation, immutable citations, and durable
  multi-service history.
- verified REST, Kafka, data-access, and combined Mermaid projections built only
  from confidence-qualified stored relations/interactions, with deterministic
  limits and edge-to-source evidence.
- a complete Vue interface for multi-service chat, catalog registration and
  editing, manual reindexing, live indexing status, verified architecture
  details, immutable evidence links, safe Mermaid rendering, and runtime LLM
  provider configuration.

## Global fact search

Open **Search** in the header or press **Cmd+K** (**Ctrl+K** on Windows and Linux).
Enter part of an API path, topic, table or service name. Results show the owning
service and any confirmed uses, including reads, writes, producers and consumers.
Use the arrow keys and Enter to open a card, or follow **Source** directly to the
indexed revision. Each example on a fact card has its own source reference.

Search reads PostgreSQL directly and needs no LLM, embeddings or service selection.
It includes active services with a successful index and excludes retired evidence.
Migration V33 enables PostgreSQL's `pg_trgm` extension for substring lookups.

To run the optional PostgreSQL regression test, point `FACT_TEST_DB_URL` (a JDBC URL),
`FACT_TEST_DB_USER` and `FACT_TEST_DB_PASSWORD` at an empty, migrated test database
and run `./mvnw -Dtest=JdbcFactLookupIT test`. The test rolls back its fixtures.

## Impact Analysis

Open an endpoint, event, or table in a service's architecture inventory and select
**Impact Analysis**. The report covers active catalog services. Its first screen lists
each reachable service once. Expand a row to trace a path and open the source at its
indexed commit. An endpoint starts with its callers, a topic with its subscribers,
and a table with its readers and writers.

A confirmed path has evidence for every transition. When the index shows that a
service receives an event and makes a call, but cannot connect the handler to that
call, the report marks the path as a candidate and identifies the gap. The search
continues along that branch. A second confirmed path to the same service retains
its own status. Topic subscriptions with a matching name and unknown cluster
appear separately and do not extend the graph.

Coverage lists the services checked and the reason for each omission. It describes
the indexed revisions and supported analyzers. A separate notice identifies an
interrupted traversal. Results and path pages refer to the same revision. Refresh
the report after a revision change.

Impact Analysis reads the stored projection independently of chat retrieval and
`ARCHMIND_RETRIEVAL_PATHS_ENABLED`. Migration V35 retains the source fact IDs used
to open a resource from its card. On upgrade the reconciliation worker republishes
existing projections from indexed facts. Run the PostgreSQL regression with
`./mvnw -Dtest=JdbcImpactAnalysisIT test` against the migrated test database above.

## Connect an IDE or agent over MCP

ArchMind serves read-only tools over stateless Streamable HTTP at
`/archmind/mcp` with the default context path. To enable the endpoint, set
`ARCHMIND_MCP_ENABLED=true`, supply a dedicated `ARCHMIND_MCP_TOKEN` in the
server environment, and restart ArchMind. Generate a token with
`openssl rand -hex 32`. Anyone holding it can query evidence across the
instance's active catalog. Use HTTPS for remote access. To rotate access,
replace the token, restart ArchMind and update the clients.

For Claude Code, export the issued token in the client environment and run
the following command with the URL of your instance:

```sh
claude mcp add --transport http archmind https://archmind.example.com/archmind/mcp \
  --header "Authorization: Bearer ${ARCHMIND_MCP_TOKEN}"
```

For Cursor, add this entry to your user-level `~/.cursor/mcp.json` and make
the token available in Cursor's environment:

```json
{
  "mcpServers": {
    "archmind": {
      "url": "https://archmind.example.com/archmind/mcp",
      "headers": { "Authorization": "Bearer ${env:ARCHMIND_MCP_TOKEN}" }
    }
  }
}
```

| Tool | Use |
| --- | --- |
| `list_services` | Discover active service IDs, branches and indexed commits. Follow `nextOffset` for more services. |
| `search_facts` | Find a published fact by literal name and inspect its source and usages. |
| `verified_graph` | Read verified edges and their evidence for up to 50 selected services. Check projection availability and truncation. |
| `resolve_impact` | Pass a search result's `serviceId` and fact `id` to obtain impact resource IDs. |
| `analyze_impact` | Inspect affected services, coverage and candidate status for a resource. |
| `impact_paths` | Pass the resource ID, affected service ID and analysis revision to read path evidence. Follow `nextCursor` for further paths. |
| `hybrid_retrieval` | Retrieve ranked evidence for a question within selected service IDs, using the instance's configured retrieval capabilities. |

For example, ask your agent to find a resource by name, trace the affected
services and cite the indexed files. The agent can follow the fact, resource
and service IDs through the three impact tools. If a revision changes
between pages, rerun the analysis to obtain a fresh revision.

## Toolchain

| Component | Pinned version |
| --- | --- |
| Spring Boot | 4.1.0 |
| Spring AI BOM | 2.0.0 |
| Java | 21 |
| Maven Wrapper | 3.3.4 / Maven 3.9.12 |
| Lombok | 1.18.46 |
| Node.js | 24.18.0 LTS |
| npm | 11.18.0 |
| Mermaid | 11.12.2 in `package-lock.json` |
| Vue | 3.5.40 in `package-lock.json` |
| Vite | 8.1.5 in `package-lock.json` |
| Vitest | 4.1.10 in `package-lock.json` |
| PostgreSQL image | PostgreSQL 18 + pgvector 0.8.5 |

The root Maven build installs the pinned Node/npm toolchain below `target/`;
global Node and npm installations are not used by the combined build.

## Repository layout

```text
backend/     Spring Boot sources, Flyway migrations, and tests
frontend/    Official Vue TypeScript/Router scaffold and application shell
docs/        Implementation plan and decisions
Dockerfile   Reproducible single-application image
Dockerfile.local
              Public-image build used only by the local Compose stack
docker-compose.yml
              Local ArchMind, PostgreSQL/pgvector, and Ollama stack
pom.xml      The only Maven project and executable build
```

All backend boundaries are in-process packages under
`kz.kazdream.archmind`. There are no deployable sub-applications or separate
frontend runtime.

## Build and test

Use Java 21 and the Maven wrapper. The first build downloads Maven and npm
dependencies. From the repository root run:

```bash
./mvnw clean verify
```

The build installs the pinned Node/npm toolchain, runs the Java and Vue unit
tests, type-checks the frontend, and packages its assets in
`target/archmind.jar`. Tests use mocks or in-memory collaborators and do not
start the application, PostgreSQL, containers, or a browser.

### Independent frontend build

Use the pinned versions from `.nvmrc` and `frontend/package.json`:

```bash
cd frontend
npm ci
npm test
npm run build
```

For local UI development only, `npm run dev` starts Vite. It is not a production
service; the production application serves the compiled assets from Spring
Boot.

## Vue interface

The packaged application exposes hash-based routes that reload through the
single Spring Boot root resource without a separate frontend server:

| Route | Workflow |
| --- | --- |
| `/#/chat` | Select one or more active services, ask a question, and inspect answer evidence and an optional verified diagram |
| `/#/services` | List, register, edit, activate, and manually reindex services |
| `/#/operations` | Compare each active service's publication and latest attempt, inspect branch, projection and vector status, and open the service for recovery |
| `/#/services/{id}` | Inspect the last indexed commit, semantic search coverage, live/recent jobs, verified APIs, Kafka relations, tables, and service dependencies |
| `/#/settings` | Select, test, save, enable, and hot-apply an LLM provider without restarting ArchMind |

When chat returns `INSUFFICIENT_DATA`, the reply explains which check prevented
an answer and lists indexing issues in the selected services. Expand
**Unconfirmed observations** to inspect up to eight examples, each with a
repository, commit and source range. The chat history keeps the diagnostics
recorded for that turn.

The details view derives architecture sections from verified relation and
interaction read models. Projection-backed REST and dependency sections expose
their availability; a non-`READY` projection is never rendered as a factual
empty list.
The service page tracks semantic search separately. When enabled, pending
chunks keep refreshing on a bounded timer after the source job finishes.
Active indexing jobs are polled with a bounded timer that stops on a terminal
state or when the view is left. The catalog reads every unfinished run through a
single request, so watching an index costs the same whether the catalog holds
one service or fifty, and it refreshes the catalog rows only when a run changes
state. The cadence starts at two seconds and relaxes as a run goes on, pauses
while the browser tab is hidden, and backs off while the backend is unreachable.
A run reports its two passes — the repository-wide context read and the analysis
of each file — as a labelled progress bar with an estimate of the time left, on
both the catalog card and the service page. Stop queued or running work from
the service page. Queued jobs stop immediately. A running worker checks for
cancellation at file boundaries. Cancellation discards the attempt's staged
changes and leaves the previous publication available.
Mermaid runs in strict mode and rendered SVG is
checked for executable content before insertion; a diagram failure does not
hide the textual answer or its evidence.

## Run locally

Source indexing, structured answers and lexical search need only ArchMind and
PostgreSQL 18 with pgvector. For a host-process run, start PostgreSQL and
follow the application steps below. The Compose file starts dependencies by
default and includes a commented application service. The full dependency
stack also starts Ollama and downloads `nomic-embed-text:v1.5` and a chat model
into a persistent volume. Model-generated chat remains disabled until an
operator enables a chat model on `/#/settings`.

```bash
docker compose up --build
```

Open `http://localhost:8080/archmind/` after starting ArchMind. Named volumes
preserve PostgreSQL data and the Ollama models across restarts. To check the
dependencies, run the following commands.

```bash
docker compose ps
docker compose logs --follow postgres
```

`docker compose down` stops the stack without deleting local data. To recreate
the database and model cache from scratch, use `docker compose down --volumes`.

The local stack accepts the following optional host environment variables:

| Environment variable | Default |
| --- | --- |
| `ARCHMIND_PORT` | `8080` |
| `POSTGRES_PORT` | `5432` |
| `OLLAMA_PORT` | `11434` |
| `DB_NAME` | `archmind` |
| `DB_USERNAME` | `archmind` |
| `DB_PASSWORD` | `archmind-local` |
| `JAVA_OPTS` | `-Xms128m -Xmx512m` |
| `ARCHMIND_GITLAB_API_BASE_URL` | `https://gitlab.com/api/v4` |
| `ARCHMIND_GITLAB_ACCESS_TOKEN` | empty |
| `ARCHMIND_GITLAB_WEBHOOK_SECRET` | empty |
| `ARCHMIND_GITHUB_API_BASE_URL` | `https://api.github.com` |
| `ARCHMIND_GITHUB_ACCESS_TOKEN` | empty |
| `ARCHMIND_GITHUB_WEBHOOK_SECRET` | empty |
| `ARCHMIND_GITEA_API_BASE_URL` | `https://gitea.com/api/v1` |
| `ARCHMIND_GITEA_ACCESS_TOKEN` | empty |
| `ARCHMIND_GITEA_WEBHOOK_SECRET` | empty |
| `ARCHMIND_SETTINGS_ENCRYPTION_KEY` | empty; required to persist API keys |
| `ARCHMIND_SETTINGS_ADMIN_TOKEN` | empty; Settings writes are disabled |
| `ARCHMIND_SETTINGS_ALLOW_LOOPBACK_WRITES` | `false`; local-development escape hatch |
| `ARCHMIND_SETTINGS_ALLOWED_PROVIDER_ORIGINS` | empty |
| `ARCHMIND_LINKING_POLL_INTERVAL` | `1s` |
| `ARCHMIND_LINKING_INITIAL_DELAY` | `0s` |
| `ARCHMIND_LINKING_LEASE_DURATION` | `2m` |
| `ARCHMIND_LINKING_HEARTBEAT_INTERVAL` | `2s`; must be shorter than the lease duration |
| `ARCHMIND_LINKING_MAX_JOBS_PER_POLL` | `100` |
| `ARCHMIND_RETRIEVAL_PATHS_ENABLED` | `false`; enable only after full reindex and projection smoke tests |
| `ARCHMIND_CHAT_RATE_LIMIT_ENABLED` | `true`; disable only where another component already limits chat |
| `ARCHMIND_CHAT_RATE_LIMIT_PER_CLIENT_PERMITS` | `20` |
| `ARCHMIND_CHAT_RATE_LIMIT_PER_CLIENT_WINDOW` | `1m` |
| `ARCHMIND_CHAT_RATE_LIMIT_GLOBAL_PERMITS` | `600` |
| `ARCHMIND_CHAT_RATE_LIMIT_GLOBAL_WINDOW` | `1h` |

For example, pass a token without committing it:

```bash
ARCHMIND_GITHUB_ACCESS_TOKEN=your-token docker compose up --build
```

### IntelliJ Spring Boot run

For a local IntelliJ run with semantic search disabled, start PostgreSQL and
build the frontend.

```bash
docker compose up -d postgres
./mvnw process-resources
```

Reload the Maven project after changes to `pom.xml`, then configure these
environment variables in the Spring Boot run configuration:

```text
DB_URL=jdbc:postgresql://localhost:5432/archmind
DB_USERNAME=archmind
DB_PASSWORD=archmind-local
ARCHMIND_EMBEDDING_ENABLED=false
```

Embedding processing and semantic queries are disabled by default. To use
local Ollama, run `docker compose up -d ollama` and
`docker compose run --rm ollama-model`. Configure an approved endpoint
(`ARCHMIND_EMBEDDING_BASE_URL=http://localhost:11434/v1` for local Ollama),
set `ARCHMIND_EMBEDDING_ENABLED=true` and restart ArchMind. Existing pending
work resumes without another index. The commented Compose application
example explicitly enables this option for its Ollama service.

`process-resources` builds Vue and copies `frontend/dist` into the Spring Boot
static resource output. Restart Spring Boot after rebuilding the frontend
because the root welcome-page mapping is established during application
startup.

For a host-process development run instead of Compose, start only PostgreSQL:

Start PostgreSQL 18 with pgvector:

```bash
docker run --name archmind-postgres --rm \
  -e POSTGRES_DB=archmind \
  -e POSTGRES_USER=archmind \
  -e POSTGRES_PASSWORD=archmind-local \
  -p 5432:5432 \
  pgvector/pgvector:0.8.5-pg18
```

In another terminal, build and start the executable:

```bash
./mvnw clean package
DB_URL=jdbc:postgresql://localhost:5432/archmind \
DB_USERNAME=archmind \
DB_PASSWORD=archmind-local \
java -jar target/archmind.jar
```

Open `http://localhost:8080/archmind/`. Flyway runs automatically and must be
allowed to execute `CREATE EXTENSION IF NOT EXISTS vector` on first startup.

Runtime database settings:

| Environment variable | Default |
| --- | --- |
| `DB_URL` | `jdbc:postgresql://localhost:5432/archmind` |
| `DB_USERNAME` | `archmind` |
| `DB_PASSWORD` | empty |
| `FLYWAY_ENABLED` | `true` |
| `PORT` | `8080` |

Chat-model calls are disabled by default. Configure them at `/#/settings`.
ArchMind supports native Ollama and Anthropic protocols, Azure OpenAI, and an
OpenAI-compatible adapter with presets for OpenAI, DeepSeek, Kimi, Gemini,
Mistral, Groq, xAI, OpenRouter, Together, Fireworks, Perplexity, LM Studio, and
vLLM. The selected configuration is resolved at the start of every chat turn,
so a saved enabled revision applies to the next request without an application
restart. Direct structured answers and confirmed insufficient-data refusals do
not call a model.

API credentials are encrypted with AES-256-GCM before PostgreSQL persistence.
Generate the deployment master key outside the repository, for example with
`openssl rand -base64 32`, and provide it as
`ARCHMIND_SETTINGS_ENCRYPTION_KEY`. Enable Settings writes with
`ARCHMIND_SETTINGS_ADMIN_TOKEN`. For an explicitly local development process,
`ARCHMIND_SETTINGS_ALLOW_LOOPBACK_WRITES=true` permits direct socket-loopback
requests without a token; it must not be used behind a proxy. Custom provider
origins must also appear in
the comma-separated `ARCHMIND_SETTINGS_ALLOWED_PROVIDER_ORIGINS` allowlist.
Built-in exact origins and literal loopback endpoints are allowed directly;
redirects and cloud metadata endpoints are rejected. Cloud configurations
require an explicit acknowledgement that retrieved repository excerpts may be
sent to that provider.

Settings is the only way to configure a chat model. The former
`ARCHMIND_CHAT_*` plus Spring AI `ChatModel` fallback has been removed; a
deployment without an enabled Settings revision refuses chat-model calls
instead of routing them elsewhere. The retained `ARCHMIND_CHAT_RETRIEVAL_LIMIT`,
`ARCHMIND_CHAT_MAX_CONTEXT_CHARACTERS`, and
`ARCHMIND_CHAT_MINIMUM_EVIDENCE_CONFIDENCE` variables bound retrieval and
grounding, not the provider. See
[LLM provider settings](docs/llm-settings.md) for the provider matrix, fields,
API contract, security model, and Docker networking notes.

`POST /api/chat` is admission controlled before it reaches retrieval, embedding,
or the chat model, so a retry loop or a forgotten browser tab cannot spend the
provider budget. Every turn passes two limits: one for the calling client,
`ARCHMIND_CHAT_RATE_LIMIT_PER_CLIENT_PERMITS` per
`ARCHMIND_CHAT_RATE_LIMIT_PER_CLIENT_WINDOW`, and one for the deployment as a
whole, `ARCHMIND_CHAT_RATE_LIMIT_GLOBAL_PERMITS` per
`ARCHMIND_CHAT_RATE_LIMIT_GLOBAL_WINDOW`. A refused turn costs no provider call
and answers `429` with a `Retry-After` header and the code `CHAT_RATE_LIMITED`
or `CHAT_QUOTA_EXCEEDED`. Each limit is a token bucket: a client may spend its
permits at once, then earns one back every window divided by permits.

The client is the remote address the servlet container reports, which behind a
proxy is only as trustworthy as that proxy, and a chat session identifier is
chosen by the caller rather than issued to it; the deployment-wide quota is the
limit that still holds when the address is shared, forged, or rotated. Counters
are held in the application instance, so a replicated deployment admits up to
replicas x permits, and restarting it clears them. Refusals appear on the
Prometheus endpoint through the `status` tag of the `http.server.requests`
meter.

Repository providers are configured only through runtime environment variables.
Each registered service names its provider, and only that provider's adapter
reads it. GitLab:

| Environment variable | Default |
| --- | --- |
| `ARCHMIND_GITLAB_API_BASE_URL` | `https://gitlab.com/api/v4` |
| `ARCHMIND_GITLAB_ACCESS_TOKEN` | empty |
| `ARCHMIND_GITLAB_WEBHOOK_SECRET` | empty; webhook ingress unavailable |
| `ARCHMIND_GITLAB_CONNECT_TIMEOUT` | `3s` |
| `ARCHMIND_GITLAB_READ_TIMEOUT` | `10s` |

GitHub (github.com or GitHub Enterprise):

| Environment variable | Default |
| --- | --- |
| `ARCHMIND_GITHUB_API_BASE_URL` | `https://api.github.com` |
| `ARCHMIND_GITHUB_ACCESS_TOKEN` | empty |
| `ARCHMIND_GITHUB_WEBHOOK_SECRET` | empty; webhook ingress unavailable |
| `ARCHMIND_GITHUB_CONNECT_TIMEOUT` | `3s` |
| `ARCHMIND_GITHUB_READ_TIMEOUT` | `20s` |

For GitHub Enterprise, set the API base URL to the instance's REST root, for
example `https://github.example.com/api/v3`. Public github.com repositories can
be read without a token, but the unauthenticated rate limit is low enough that a
personal access token with `public_repo` (or `repo` for private repositories) is
recommended for indexing.

Gitea (gitea.com or self-hosted Gitea):

| Environment variable | Default |
| --- | --- |
| `ARCHMIND_GITEA_API_BASE_URL` | `https://gitea.com/api/v1` |
| `ARCHMIND_GITEA_ACCESS_TOKEN` | empty |
| `ARCHMIND_GITEA_WEBHOOK_SECRET` | empty; webhook ingress unavailable |
| `ARCHMIND_GITEA_CONNECT_TIMEOUT` | `3s` |
| `ARCHMIND_GITEA_READ_TIMEOUT` | `20s` |

For self-hosted Gitea, set `ARCHMIND_GITEA_API_BASE_URL` to the instance's REST
v1 root, for example `https://gitea.example.com/api/v1`. Access tokens are sent
with the `Authorization: token <token>` header and need read access to the
registered repositories.

The access token must be able to read every registered project and branch.
Catalog registration and source-configuration changes validate that access;
rate limits and transient failures return retryable service-unavailable
responses, while missing or mismatched projects and branches are rejected as
permanent configuration errors.

## Organization discovery

Discovery is off by default. The current sign-in adapter supports one explicitly
configured local operator. Use it in an isolated pilot. Repository-wide access
enforcement and production identity integration remain separate work. The
inherited access count shows enabled principals with a grant on the target
group or an ancestor. Discovery grants no access to the provider and a listing
does not establish that a repository is deployed.

1. Configure the Gitea v1 API base above and a read-only token for approved
   organizations, repository metadata, branches and source. Confirm the
   installation's generated OpenAPI, pagination headers and HTTP clone URL
   origin against that base. Only one installation is supported.
2. Keep authentication enabled. Change **both** `ARCHMIND_AUTH_USERNAME` and
   `ARCHMIND_AUTH_PASSWORD` from the shipped defaults. Apply the migrations with
   discovery off. Provision the approved local operator explicitly. For example,
   in psql replace `pilot-operator` with the configured username.

   ```sql
   WITH principal AS (
       INSERT INTO access_principal (issuer, subject, enabled)
       VALUES ('local', 'pilot-operator', true)
       RETURNING id
   )
   INSERT INTO administrator_grant (principal_id) SELECT id FROM principal;
   ```

3. Set `ARCHMIND_DISCOVERY_ENABLED=true`, restart, sign in and open discovery
   from the service catalog. Add the approved organization and optionally a
   catalog group. Run a scan and review the latest complete preview. Scans
   request 50 repositories per page and stop at 2,000 pages or 50,000 entries.
   A newer scan supersedes the previous preview even when it fails.
4. Select up to 1,000 new projects and override conflicting names. Archived,
   empty, forked and branchless repositories are ineligible. Existing entries,
   including inactive ones, retain their group, branch and activation state.
   The import receipt shows registration and the initial pinned indexing job
   separately. Retry failed import items from the receipt. Use the catalog's
   reindex action for an indexing job that failed after acceptance.

| Environment variable | Default | Effect |
| --- | --- | --- |
| `ARCHMIND_DISCOVERY_SCHEDULING_ENABLED` | `false` | Scan enabled subscriptions automatically. Each defaults to six hours. |
| `ARCHMIND_DISCOVERY_POLL_DELAY` | `5s` | Delay between scan worker polls, including manual scans. |
| `ARCHMIND_DISCOVERY_RECONCILIATION_ENABLED` | `false` | Check active catalog branches, including manually registered sources, for missed pushes. |
| `ARCHMIND_DISCOVERY_RECONCILIATION_INTERVAL` | `15m` | Per-service interval with 10% jitter. Tune to provider capacity. |

The master switch gates all three workers. Pause a subscription to prevent new
scans and registrations. Configure push webhooks separately using the provider
instructions below. ArchMind never creates hooks or modifies provider settings.
Loss of provider access leaves the catalog intact. Inspect `branch_head_check`
and the application log for branch check failures.

Discovery endpoints are under `/archmind/api/discovery`. Writes require the
session cookie and `X-ArchMind-Discovery: 1`. Preview and receipt project IDs are
decimal strings. Preserve them as keys in `selectedNames` so large provider IDs
stay exact. Use an empty string for the default name or supply a name override.
Reuse the same `idempotencyKey` for retries of the same request. A changed
request under that key returns HTTP 409. Revoke the administrator grant
to stop access for an existing session. The database keeps
scan previews, import receipts and authorization events until an operator
applies a retention policy.

## Service catalog API

Catalog endpoints are available below the `/archmind` application context. The
controller-relative paths are:

| Method and path | Purpose |
| --- | --- |
| `POST /api/services` | Register a source repository for indexing |
| `GET /api/services` | List all active and inactive services |
| `GET /api/services/{id}` | Inspect one service and its indexing read model |
| `PUT /api/services/{id}` | Replace mutable catalog configuration |
| `DELETE /api/services/{id}` | Remove a service and its ArchMind-owned indexed data |
| `PATCH /api/services/{id}/activation` | Activate or deactivate a service |
| `GET /api/services/{id}/status` | Read activation, indexing status, projection status and `embeddingCoverage` |
| `POST /api/services/{id}/embeddings/retry` | Requeue failed current embeddings for one active service and return `{"requeued": 2}` (example) |
| `POST /api/services/{id}/reindex` | Request a commit-pinned full reindex |
| `GET /api/services/{id}/indexing-jobs` | List recent durable indexing jobs |
| `GET /api/services/{id}/indexing-jobs/{jobId}` | Inspect job progress and failure status |
| `POST /api/services/{id}/indexing-jobs/{jobId}/cancel` | Ask a queued or running job to stop |
| `GET /api/indexing-jobs/active` | Read every unfinished job across the catalog in one request |
| `GET /api/operations/services?offset=0&limit=50` | Read an active service snapshot with `items`, `hasMore` and `asOf`. Offset must be nonnegative and limit must be 1–100 |
| `GET /api/service-groups` | List the group tree ordered by materialized path |
| `POST /api/service-groups` | Create a top-level group or a subgroup |
| `PUT /api/service-groups/{id}` | Rename a group or move it under another parent |
| `DELETE /api/service-groups/{id}` | Delete a group that holds no services or subgroups |

Groups are an optional operator-owned taxonomy over the catalog. They nest
through `parentGroupId` up to ten levels and carry a `path` of slugs derived
from the group names, which is unique among siblings. A service references at
most one group through the optional `groupId` of its create and update request;
omitting it leaves the service ungrouped. Renaming or moving a group rewrites
the paths of its whole subtree in one transaction, and a group that still holds
services or subgroups is rejected with `GROUP_NOT_EMPTY` instead of cascading a
delete. In chat, selecting a group adds every active service in its subtree,
including members hidden by the name filter. Clearing a selected group removes
its members. The chat request still contains explicit service IDs, and later
group edits leave past conversations unchanged.

Every service declares its `provider` (`GITLAB`, `GITHUB`, or `GITEA`). `providerProjectId`
is the provider's own numeric project/repository id; it may be omitted, in which
case ArchMind resolves it from `repositoryUrl` through that provider's API
before registration completes.

Repository URLs and branch refs are normalized on write. Service names are
unique, and so is each `(provider, providerProjectId)` pair. Catalog edits cannot
set indexing results, including detected repository technology. The indexing
module uses the in-process `CatalogIndexingStatusPort`, and only a successful
publication advances `lastIndexedCommit`. The status API reports the published
`lastIndexingStatus` separately from `latestAttemptStatus` and
`latestAttemptCommit`. During indexing ArchMind selects
the dominant language and framework from repository evidence, records an exact
framework version when it can be determined safely, and may record the dominant
build tool. Unknown properties are omitted rather than guessed. Provider,
repository, provider project, and indexed-branch
changes are rejected with
`SOURCE_CHANGE_REQUIRES_DEACTIVATION` while a service is active; deactivation
must be a separate completed request before the source edit. After deactivation,
an accepted source change transactionally retires the old source's active files,
evidence, chunks, embeddings, and supported knowledge and resets the service to
`NOT_INDEXED`. A repository-URL change creates a new repository identity rather
than rewriting the old one, while a branch change keeps the repository identity
but retires its old active knowledge. Immutable historical evidence and its
original repository URL remain available to citations already stored in chat
history. Reactivate the service, then request and complete a new full index
before relying on the reconfigured service or its webhooks.

Do not commit real credentials in `.env`, YAML, or source files.

Register each repository, then request its mandatory initial full index before
relying on push webhooks. Language and framework are intentionally absent from
the request because they are detected from the commit-pinned repository:

```bash
curl --fail-with-body \
  --request POST http://localhost:8080/archmind/api/services \
  --header 'Content-Type: application/json' \
  --data '{
    "name": "source-service",
    "provider": "GITLAB",
    "repositoryUrl": "https://gitlab.example.com/platform/source-service.git",
    "providerProjectId": 4101,
    "indexedBranch": "main",
    "active": true
  }'
```

A GitHub repository is registered the same way. Omitting `providerProjectId`
lets ArchMind resolve it from the repository URL:

```bash
curl --fail-with-body \
  --request POST http://localhost:8080/archmind/api/services \
  --header 'Content-Type: application/json' \
  --data '{
    "name": "consumer-service",
    "provider": "GITHUB",
    "repositoryUrl": "https://github.com/owner/consumer-service",
    "indexedBranch": "main",
    "active": true
  }'

curl --fail-with-body \
  --request POST http://localhost:8080/archmind/api/services/SERVICE_UUID/reindex

curl --fail-with-body \
  http://localhost:8080/archmind/api/services/SERVICE_UUID/indexing-jobs
```

Repeat this for the second repository and wait for job status `COMPLETED` plus
catalog status `SUCCEEDED`. A first push with no successful branch frontier is
not allowed to masquerade as a complete repository index.

## Grounded chat API

| Method and path | Purpose |
| --- | --- |
| `POST /api/chat` | Ask a question for one or more selected service IDs |
| `POST /api/chat/scope/neighbors` | Suggest active services one confirmed hop from the selected service IDs |
| `POST /api/chat/messages` | Equivalent message-oriented ask endpoint |
| `GET /api/chat/sessions?offset=0&limit=30` | List conversations by most recent activity (maximum page size 100) |
| `GET /api/chat/sessions/{id}` | Read durable messages, selections, modes, and citations |
| `POST /api/diagrams` | Generate a verified REST, Kafka, data, or combined projection |

Use the scope picker to search by name or add an entire group. Bulk additions
that would exceed 50 services leave the selection unchanged. Named presets save
a snapshot of service IDs per signed-in user in this browser. Applying a preset
replaces the selection and skips services that have since left the active catalog.

Related services are suggestions only. Each names a selected service and a
canonical resource connecting it to the suggested service. Both interactions
must be current, confirmed, supported by evidence and form a directed path
through that resource in either direction. The API returns both interaction IDs.

Exact supported relation questions are formatted directly from PostgreSQL.
To continue a conversation, send its `sessionId` with the next question.
The chat can reopen or share a conversation through `/#/chat/{sessionId}`.
Opening a shared link requires the same application access as opening chat.
Recent turns can help resolve a reference in a follow-up. The model sees up to
three prior questions (500 characters each) and their answers (1,000 characters
each), limited to turns within the currently selected services. New claims must
cite evidence retrieved for the current question.

New responses include `passages` with the supporting evidence IDs for each
claim. The transcript uses these IDs for numbered Markdown footnotes and
restores the answer and its verified diagram on reload. Legacy messages keep
their original text and source list.
The structured response is validated claim by claim: unknown evidence IDs,
uncited claims, invented relations, and relation endpoint/type mismatches cannot
reach rendered text. When no supported claim remains, the response is exactly
`Недостаточно данных для подтверждённого ответа.` Provider failures are returned
separately as `503 CHAT_PROVIDER_FAILURE`.

Answered chat responses can include an optional `diagram`. A direct relation
answer constrains it to the retrieved, cited relation IDs; an explicit diagram
question can request an automatic type projection when no relation subset was
retrieved.

## Verified diagrams

`POST /api/diagrams` accepts a question, one-to-fifty selected service IDs, an
optional `AUTO`, `REST`, `KAFKA`, `DATA`, or `COMBINED` type, and optional stable
node/edge selections. Supplied selections are validated against the complete
verified projection, so unknown or out-of-scope IDs fail with
`INVALID_DIAGRAM_SELECTION` and cannot reach Mermaid output.

Legacy Kafka/data diagrams read supported relations. REST and verified flow
diagrams read only confirmed interactions whose selected services are active,
successfully indexed, projection-`READY`, and backed by every required active
evidence role. Output ordering, node identifiers, escaping, and graph caps are
deterministic. Each returned edge and node carries stable IDs and evidence IDs;
the response also includes all commit-pinned source links. A `READY` query with
no eligible edge returns `204 No Content`; a non-`READY` query returns its
projection availability and must not masquerade as an empty graph. Node and
edge caps are configured by `ARCHMIND_DIAGRAM_MAX_NODES` and
`ARCHMIND_DIAGRAM_MAX_EDGES`.

### System landscape

Open **Map** to explore confirmed interactions across active services. Select a
group to include its subgroups, then narrow the service selection or switch
between Combined, REST, Kafka, and Data. Choose a focus service to follow one
or two service hops in either direction. Each hop passes through a shared
resource. Click a node or arrow to inspect its commit-pinned sources.

Use the zoom buttons or mouse wheel to scale the map, drag or use the arrow
keys to pan, and select **Fit** to reset the view. SVG, PNG, and Mermaid exports
include the whole filtered diagram regardless of the current viewport.

`POST /api/diagrams/landscape` takes `serviceIds` (1–50), an explicit diagram
`type`, an optional `focusServiceId` within the selection, and `depth` (1 or 2,
default 1). All layers use the confirmed service/resource projection. Depth
filtering precedes the diagram limits.

## Repository webhooks and source boundary

Each provider has its own authenticated push ingress:

| Provider | Endpoint | Authentication |
| --- | --- | --- |
| GitLab | `POST /archmind/api/gitlab/webhooks/push` | `X-Gitlab-Token` equal to `ARCHMIND_GITLAB_WEBHOOK_SECRET` |
| GitHub | `POST /archmind/api/github/webhooks/push` | `X-Hub-Signature-256` HMAC of the raw body keyed with `ARCHMIND_GITHUB_WEBHOOK_SECRET` |
| Gitea | `POST /archmind/api/gitea/webhooks/push` | `X-Gitea-Signature` (or `X-Hub-Signature-256`) HMAC of the raw body keyed with `ARCHMIND_GITEA_WEBHOOK_SECRET` |

Missing or invalid credentials are rejected before the JSON payload is parsed or
a change event is published. Unknown projects, inactive services, and branches
other than the catalog's indexed branch receive an acknowledged `IGNORED`
response and do not start work. Deliveries that carry nothing to index — a
GitHub/Gitea `ping`, a tag push, a branch deletion — are acknowledged as `IGNORED`
with reason `NO_INDEXABLE_CHANGE`.

An accepted response identifies the delivered event by provider, project,
branch and target commit. Before admitting work, ArchMind checks the provider
head outside the database transaction. A duplicate for the published or
already queued head adds no work. A late delivery can reconcile a missed push
at a newer head. A gap or reported force push schedules a pinned full pass,
even when the branch returns to an earlier commit. If the provider head cannot
be verified, the webhook returns HTTP 503. Redeliver the event or request a
manual reindex after connectivity returns.

Each provider client uses bounded connection/read timeouts and classifies missing
resources, denied access, rate limiting, transient failures, and malformed
responses. Diff entries retain `ADDED`, `MODIFIED`, `DELETED`, and `RENAMED`
semantics. Target reads use the job's pinned commit and skip deleted files.
Evidence links use the registered project URL plus an immutable commit SHA
and the provider's own blob and line-anchor syntax.

In GitLab, open the project webhook settings, use the externally reachable
ArchMind URL ending in `/archmind/api/gitlab/webhooks/push`, copy the exact value of
`ARCHMIND_GITLAB_WEBHOOK_SECRET` into the secret-token field, enable only Push
events, and leave SSL verification enabled. In GitHub, open **Settings →
Webhooks → Add webhook**, use the URL ending in
`/archmind/api/github/webhooks/push`, set the content type to
`application/json`, copy `ARCHMIND_GITHUB_WEBHOOK_SECRET` into the secret field,
and select only the Push event. In Gitea, open **Settings → Webhooks → Add
Webhook → Gitea**, use the URL ending in `/archmind/api/gitea/webhooks/push`,
set HTTP Method to `POST` and Content Type to `application/json`, copy
`ARCHMIND_GITEA_WEBHOOK_SECRET` into the Secret field, and trigger on Push
events. Use a test push only after the initial full job
succeeds; verify the returned stable project/branch/commit identity and the
matching job in service details. Note that a webhook needs an ArchMind URL the
provider can reach — a local instance behind NAT will not receive github.com
deliveries, so use manual reindexing there.

## Incremental indexing

The isolated company pilot covers **Gitea and GitLab only**. Keep
`ARCHMIND_INDEXING_WORKERS=1` for the pilot. Each application instance
admits one to four indexing attempts at a time. Independent branches can run
in parallel while jobs on one branch remain ordered. Each API origin has a
separate request budget shared across workers. See the
[capacity measurements and rollback steps](docs/operations.md#parallel-indexing-capacity)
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

### Excluding files from the index

Not every file of a repository carries architecture knowledge. Lock files,
minified bundles, build output, vendored dependencies, generated sources, and
binary assets would otherwise be chunked and embedded like source, which costs
embeddings and pushes real code out of a top-k semantic search.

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

Example configuration for custom source roots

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
distance. Source content is `COMPANY_NETWORK_ONLY`; calls are disabled by
default. Set `ARCHMIND_EMBEDDING_ENABLED=true` and
`ARCHMIND_EMBEDDING_BASE_URL` only for the approved internal OpenAI-compatible
endpoint. Batch size, retry count/delay, lease, polling, and timeouts have
separate `ARCHMIND_EMBEDDING_*` settings in `application.yml`.

### Failure recovery

Start with **Operations** and the [operator runbook](docs/operations.md) for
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

- `RETRYABLE` means the source or database failure was transient; restore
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
  session and an active service. Before granting company access, enforce
  the service maintainer permission on this operation as part of plan C.
- During upgrade, stop old writers before starting the new version. Legacy
  partial or failed attempts may have modified live files. ArchMind hides
  uncertain publications and requires a full rebuild before serving them.
  A `LEGACY_REINDEX_REQUIRED` recovery uses the provider's branch head. Source
  lookup retries survive a restart. After a cancelled or terminally failed
  rebuild, request a manual full index.
- During a PostgreSQL outage, restore the same persistent database and restart
  one ArchMind instance. Flyway validates before work resumes.
- A chat timeout returns `CHAT_PROVIDER_FAILURE`; it never fabricates or
  persists an assistant answer. Direct structured answers remain available.

Job APIs and logs expose service, job, branch, commit, counts, attempts,
timestamps, duration, a sanitized failure class, and — for a failed or retryable
job — a redacted failure detail: the exception chain and its top application
stack frames, capped at 4000 characters. Redaction replaces URL credentials,
secret-looking parameters, authorization headers, and provider access tokens
with `***`. Set `ARCHMIND_INDEXING_RECORD_FAILURE_DETAIL=false` to store the
failure class alone. Job APIs never include source text or full provider
response bodies.

## Cross-service architecture projection

After a successful indexed commit, a durable reconciliation job runs every
registered capability resolver over generic stored nodes, relations, and
evidence. Each resolver declares the generic node and relation types it reads,
and for each type how far it reaches — the reconciled service, other published
services, or both — and how much of the fact it needs: identity and attributes
only, or identity with every supporting evidence source. The job loads the union
of those declarations and nothing else, so a capability that links within one
repository never pulls the cross-service graph, and a capability that links
across repositories reads other services as a lookup index rather than in full.

Facts of other services are read on demand for the peers a service actually
referenced, and the evidence behind a cross-service match is loaded afterwards
for the facts that matched. A fact identified during matching but gone or
unsupported when its evidence is requested leaves the interaction unconfirmed;
it is never published as an interaction without sources.

Reconciliation atomically publishes a recomputable bipartite projection:

```text
SERVICE -> CANONICAL_RESOURCE -> SERVICE
```

Canonical resource kinds and interaction types are open strings. Current
adapters conventionally emit `EVENT_CHANNEL`, `DATA_RESOURCE`, and
`API_ENDPOINT`; unknown future kinds are persisted and rendered with a generic
fallback. Linking core contains no Java/Spring/Kafka/JDBC types and never
selects behavior from repository or service names.

Every interaction has a deterministic UUID, resolver/version, confidence, and
required evidence roles. Active reads require a `READY` frontier for the exact
catalog commit and resolver/analysis contract, plus active evidence for every
required role. Reconciliation uses a leased `SKIP LOCKED` queue; computation is
outside the publish transaction, and commit/generation are rechecked before
replacement. A stale indexing completion cannot roll catalog metadata back or
enqueue obsolete work.

## Hybrid retrieval

The in-process retrieval interface combines supported architecture relations,
the active cross-service interaction projection, PostgreSQL full-text matches,
and pgvector cosine neighbors. SQL applies the selected active-service set
before ranking, results retain repository/commit/file/line evidence, shared
chunks are fused deterministically, and the final context is size-bounded.
Recognizable Kafka/table facts continue to read their existing structured
relations. HTTP direct facts read only the active interaction projection and
return projection availability when it is not ready.

Flow questions search deterministic confirmed paths only when at least two
services are selected and every selected frontier is `READY`. Text or semantic
retrieval may choose path seeds, but cannot create an edge. Paths bypass hybrid
candidate fusion, are bounded to six interactions by default (hard maximum
eight), and require at least `0.8` confidence per interaction. Equivalent RU
and EN flow intents use the same generic retrieval mode and ordered path IDs.

See [the retrieval evaluation set](docs/retrieval-evaluation.md) for the
expected exact, semantic, scope-isolation, no-match, and stale-content cases.

## Repository technology detection

Technology is detector output, not service configuration. A complete index
stores file-scoped signals and reduces them to at most four commit-scoped
properties in a fixed order: primary language, primary framework, framework
version when unambiguous, and build tool. Exact ties, incomplete legacy
baselines, conflicting versions, and unsupported declarations remain unset
instead of being guessed. Catalog metadata changes only when that indexed
commit succeeds; every summary retains detector, immutable commit, file, and
line provenance when a safe line is available.

The current adapter catalog recognizes common source-file languages and inertly
inspects Maven and Gradle manifests for Spring Boot. Build scripts are never
executed, POM external entities are disabled, and unresolved Gradle version
catalog aliases remain unsupported until a repository-level adapter can prove
their cross-file relationship.

## Java REST analysis

Java source files are parsed with JavaParser rather than regular expressions.
The analyzer combines Spring class/method mappings and records controller code
symbols, inbound API endpoints, request/response types, source line evidence,
and `EXPOSES_API` relations. Spring placeholders and conditional mappings are
retained with reduced confidence and an explicit unresolved marker.

OpenFeign declarations, WebClient and RestClient chains, bound HTTP interfaces,
and RestTemplate calls produce
outbound `CODE_SYMBOL kind=HTTP_CLIENT_CALL` observations even when their target
is dynamic. File analysis performs no catalog/database lookup and never writes
a cross-service `CALLS_HTTP` architecture relation. After indexing, the HTTP
capability resolver compares stored target identity, exact method, and
placeholder-aware path against generic service aliases and exposed endpoints.
Only one unambiguous match becomes confirmed caller/exposure interactions;
dynamic, ambiguous, and currently unmatched calls remain available for later
reconciliation without entering verified paths.

YAML, YML, or JSON files named with `openapi`/`swagger`, or declaring a
top-level OpenAPI/Swagger version marker, are ingested as OpenAPI 3.x or
Swagger 2.x documents. Their operation symbols, schema types, endpoint facts,
and evidence coexist with code-derived evidence; source-specific operation
symbols keep declaration/code type conflicts visible.

Supported and explicitly unsupported HTTP libraries are listed in
`HttpClientExtensionRegistry`. Adding support requires a dedicated AST
extractor and fixtures. Known unsupported imports (currently JDK HttpClient,
OkHttp, Apache HttpClient, and Retrofit) are emitted with an `UNSUPPORTED`
analysis status and are never guessed from broad method-name or URL patterns.
The [Spring HTTP client adapter](https://docs.spring.io/spring-framework/reference/integration/rest-clients.html)
recognizes typed clients, local aliases, simple builder bases, single-return
qualified beans and static verbs. An explicit Feign URL takes precedence over
configuration and the client name. Absolute request URIs override a base.
A missing or ambiguous binding cannot supply a target. HTTP interfaces need
a same-file proxy binding through `HttpServiceProxyFactory.builderFor` with
a RestClient or WebClient adapter. An unbound exchange describes a contract.
Customizers, computed URIs and unknown factories cannot prove a call target.

### Declared HTTP journeys

After upgrading, run a full reindex of application repositories. Linking
contract 3 requires fresh facts. Flyway V46 adds ordered journeys and saves
the question used for each environment turn. Select a [declared environment](docs/environment-analysis.md)
to inspect calls, route transformations and exact handler evidence. A reverse
lookup keeps the original request direction. Every hop links to its source
revision. These results describe declared dependencies and cannot establish
runtime traffic.

The gateway adapter reads the legacy `spring.cloud.gateway.routes` and
`spring.cloud.gateway.server.webflux.routes` YAML layouts. It evaluates
shortcut Path and Method predicates, literal segments, named captures,
terminal `/**` and integer order. It applies
[StripPrefix](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webflux/gatewayfilter-factories/stripprefix-factory.html),
PrefixPath and simple SetPath substitutions in declaration order. Equal
winning orders, custom filters, regex rewrites, ambiguous handlers, unsafe
encodings, unknown targets, cycles and a seventh transition prevent
confirmation. No route creates a shortcut from caller to handler.

## AsyncAPI contracts in chat

Select a service in chat and ask “Which messages does the application receive
and on which channels?” ArchMind reads the indexed AsyncAPI contract even when
there is no analyzer for the application's programming language. Answers list
declared operations and link to their supporting lines at an immutable commit.
After upgrading an existing index, run a full reindex to discover contracts
that predate this analyzer. Subsequent changes to referenced files are picked
up by incremental indexing.

The analyzer reads AsyncAPI 2.6 and 3.x in YAML and JSON. Directions use the
application's perspective. In 2.6, `publish` means the application receives
and `subscribe` means it sends. In 3.x, the operation specifies `send` or
`receive`. Explicit request/reply declarations identify the reply direction
separately. A 3.x channel has a local identifier and an optional address.
Messages declared on a channel can appear in the contract inventory even
when no operation selects them. Their direction is then unknown.

References can point into the same file or to a relative file in the same
repository snapshot. An operation and a message defined in different files
each contribute their own source location. A missing definition leaves that
part of the answer unknown. Matching channel names across contracts do not
establish a connection between services.

Use a single document per YAML file. The analyzer skips documents that use
YAML anchors, aliases or merge keys, and resolves local references only in
`.yaml`, `.yml` and `.json` files. To bound indexing work, each contract
has an expansion budget and a ceiling of 4,096 facts. Exceeding either
limit skips that contract and logs its path.

The integration test exercises full indexing, a change to a referenced file,
its deletion, and chat history. Run `./mvnw -Dtest=AsyncApiChatIT test` with
`FACT_TEST_DB_URL`, `FACT_TEST_DB_USER` and `FACT_TEST_DB_PASSWORD` pointing
to a dedicated PostgreSQL database with pgvector available. Flyway applies
the schema and each test transaction rolls back its data.

## Event, data-access, and configuration analysis

The event/data analyzer recognizes Spring `KafkaTemplate`/`KafkaOperations`,
Kafka client `Producer`/`ProducerRecord`, and `@KafkaListener`. Static topics,
consumer groups, and event types produce normalized `KAFKA_TOPIC`,
`KAFKA_EVENT`, `PRODUCES_EVENT`, and `CONSUMES_EVENT` facts. Topic patterns,
method parameters, and unresolved expressions remain lower-confidence code
observations and never create verified topic relations.

The current Kafka capability derives a secret-free namespace hash only from an
unambiguous explicit bootstrap-server list whose endpoints include ports. It
does not assume `:9092`; conflicting Spring profile values intentionally
produce a false negative. Linking consumes only the stored generic topic node
and namespace attribute, so core code does not know the Spring property key.

Explicit JPA `@Table` mappings and `JpaRepository`/`CrudRepository` ownership
produce table and CRUD evidence. Persistent Entity fields contribute a
structured table definition: explicit `@Column`/`@JoinColumn` names and
`columnDefinition` values are retained, while Java types remain labeled as
Java types and physical names controlled by a runtime naming strategy remain
unverified. Entities without `@Table` remain unresolved. Static native
`@Query` SQL and AST-confirmed Spring JDBC calls recognize
`SELECT`/`INSERT`/`UPDATE`/`DELETE` tables; dynamic formatted table names remain
observations. PostgreSQL is confirmed from the main JDBC URL, while
ClickHouse is confirmed from ClickHouse-qualified clients/configuration. The
database capability hashes the sanitized database family, host, effective
driver port, and database. A table is eligible for a confirmed cross-service
interaction only when its schema was explicit in SQL/JPA/DDL; an unqualified
name depends on runtime `search_path` and remains at most `PROBABLE` rather than
being rewritten to a guessed schema. These Java/Spring/JDBC extractors are
current adapter capabilities, not requirements placed on indexed repositories.

Query text is resolved from the scope that declares it: fields are read across
the compilation unit, while a local variable only describes calls inside the
method declaring it. Repositories that name every statement `sql` therefore
keep one operation per method instead of sharing the first one found.

## Schema-definition analysis

The schema analyzer reads `.sql` files. `CREATE TABLE` declarations contribute
`DATABASE_TABLE` facts with structured column names, exact declared types,
nullability where explicit, primary/generated markers, and the exact source DDL
when it fits the bounded definition payload (larger declarations keep the same
source evidence link without embedding the full text).
Both inline `REFERENCES` clauses and `FOREIGN KEY` constraints — whether
declared in the table body or added by `ALTER TABLE` — become
`REFERENCES_TABLE` relations between tables. Comments, string literals, and
dollar-quoted bodies never contribute identifiers. A table observed in a query
and the same table declared in a schema file resolve to one node, so foreign
keys, definitions, and access facts describe the same table. Definitions are
stored with their evidence and selected only from active sources; retiring a
DDL safely falls back to an active Entity mapping or reports the structure as
unavailable. Repositories without schema files are unaffected.

The displayed SQL structure is one supported `CREATE TABLE` declaration, not a
reconstruction of the database after an entire migration history. At present,
`ALTER TABLE` analysis contributes verified foreign-key relations but does not
apply add/drop/rename/type changes to synthesize a later table definition.

`application.yml`, `application.yaml`, and `application.properties` contribute
non-secret repository context for placeholders, `@Value`, and
`@ConfigurationProperties`. Existing Kubernetes ConfigMaps and non-secret
environment values may refine that context; Kubernetes Secret documents are
ignored and ArchMind adds no deployment manifests. Password/token/key-like
values are redacted, resolved process environment variables are never read,
and configuration-like files are not copied verbatim into searchable chunks.
Safe context is persisted and reloaded for later incremental Java-only
changes; ambiguous values are excluded rather than guessed.

## Runtime

The container starts `/app.jar` and honors `JAVA_OPTS`. Supply credentials
and provider endpoints through the runtime environment.

ArchMind serves the UI and API below `/archmind`. Kubernetes-compatible health
probes are available at `/archmind/actuator/health/liveness` and
`/archmind/actuator/health/readiness`; Prometheus metrics are available at
`/archmind/actuator/prometheus`. `docker-compose.yml` and `Dockerfile.local`
exist only for local testing; production Compose, Kubernetes, and Helm
deployment files remain intentionally absent.

## Knowledge storage decisions

The Flyway baseline in `backend/src/main/resources/db/migration` targets an
empty PostgreSQL database. V1 enables pgvector. Each subsequent table has
one file containing its final columns, constraints, indexes, and comments.
Views are created after their dependencies. The table migrations include:

- services, repositories, branches, commits, indexed commits/files, and jobs;
- generic architecture nodes and relations with constrained MVP types;
- first-class, multi-source evidence with repository/file/line/commit/analyzer
  provenance and confidence;
- searchable code chunks and provider-neutral embedding lifecycle metadata;
- auditable chat sessions, messages, and evidence citations.

Replacing a file retires its evidence and chunks instead of destroying audit
history. Supported views expose only facts with active evidence, so retiring one
source does not hide a fact or relation that still has another source.

The `chunk_embedding` table includes a `vector(768)` column and partial HNSW cosine index,
pins active rows to the approved model/version/distance contract, and adds
leased work metadata for safe retry. PostgreSQL/pgvector remains the only text,
vector, fact, relation, and evidence store.

See [docs/implementation-plan.md](docs/implementation-plan.md) for the complete
sequence and explicit scope boundaries.
