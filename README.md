# ArchMind

ArchMind indexes Git repositories so you can find who calls an endpoint,
publishes an event or reads a table. Follow a dependency across services and
open the supporting files at the indexed commits. The results describe what
the source declares. They cannot establish which calls ran in production.

**[Run locally](#run-locally)** · [Index a repository](#index-a-repository) ·
[Build and test](#build-and-test) · [Documentation](#documentation)

## Run locally

Use JDK 21 and Docker with Compose on an isolated development machine.
Run the commands from the repository root. If you have the standalone Compose
executable, use `docker-compose` wherever you see `docker compose`. The first
build downloads Maven, Node.js, npm and project dependencies.

```sh
docker compose up -d --wait postgres
./mvnw clean verify
```

Compose starts PostgreSQL 18 with pgvector. The application service in
[docker-compose.yml](docker-compose.yml) is commented out. Run the packaged
application on the host. Enter a local operator password when prompted.

```bash
export ARCHMIND_AUTH_USERNAME=local-operator
printf 'Local operator password: ' && read -rs ARCHMIND_AUTH_PASSWORD && \
  ARCHMIND_AUTH_PASSWORD="${ARCHMIND_AUTH_PASSWORD:?Enter a nonempty password}" \
  DB_PASSWORD=archmind-local java -jar target/archmind.jar
```

Open [localhost:8080/archmind](http://localhost:8080/archmind/) and sign in
as `local-operator` with the password you entered. Authentication is enabled
by default. Keep the bundled development credentials off shared deployments.

Flyway runs on startup. The database role needs permission to enable
`vector` and `pg_trgm`. The commands assume the Compose defaults for the
database, user, password and port. If you change them, set `DB_URL`,
`DB_USERNAME` and `DB_PASSWORD` for the application too. Use `PORT` to change
the HTTP port. See [application.yml](backend/src/main/resources/application.yml)
for runtime settings.

Stop the application with Ctrl+C, then run `docker compose down`. Named
volumes preserve local data.

## Index a repository

1. Configure [provider access](docs/catalog.md#provider-configuration) for
   GitLab, GitHub or Gitea in the application environment. Restart the JAR
   after changing these settings. Keep tokens out of the repository.
2. Open **Services** and register an active service with a unique name,
   provider, repository URL and branch. ArchMind detects the technology
   from the indexed files.
3. Select **Index**. In **Operations**, check that the job completed and the
   published commit matches the expected revision. Cross-service links become
   available when the projection reaches `READY`.
4. Open **Search** with Cmd+K or Ctrl+K. Look up a path, topic, table or
   service name and follow **Source** to the indexed lines.

Use **Impact Analysis** on a resource to trace affected services. **Map**
shows confirmed connections. In **Chat**, select services to scope a question
and inspect the citations. Search and direct answers from stored facts work
without a language model or embeddings.

After the initial full index, configure [push webhooks](docs/catalog.md#push-webhooks)
or select **Reindex** to refresh manually. A failed attempt leaves the last
successful publication available. See [failure recovery](docs/indexing.md#failure-recovery).

## Optional models

Semantic search and model-generated explanations are disabled by default.
These commands start Ollama and download both models into its persistent volume.

```sh
docker compose up -d --wait ollama
docker compose run --rm ollama-model
```

- **Semantic search** uses `nomic-embed-text:v1.5`. Set
  `ARCHMIND_EMBEDDING_ENABLED=true` and restart the JAR. The default endpoint
  is `http://localhost:11434/v1`. Pending work resumes without reindexing.
  Keep repository content on approved internal endpoints.
- **Chat** uses the provider enabled in **Settings**. Set
  `ARCHMIND_SETTINGS_ADMIN_TOKEN` before startup to authorize writes.
  For local Ollama, use `http://localhost:11434` and the downloaded model
  (`gemma3:4b` by default). Saving API keys also requires
  `ARCHMIND_SETTINGS_ENCRYPTION_KEY`. Review [provider settings and data
  sharing](docs/llm-settings.md) before sending excerpts to a cloud service.

## Build and test

`./mvnw clean verify` runs Java and Vue unit tests, type-checks the frontend
and packages it in `target/archmind.jar`. The default build requires no
running database, containers or model server. For an IDE run, use
`./mvnw process-resources` to rebuild the UI, then start Spring Boot with the
same database and operator variables as above.

### Toolchain

The [Maven wrapper](.mvn/wrapper/maven-wrapper.properties) uses Maven 3.9.12.
The [root build](pom.xml) installs Node.js 24.18.0 and npm 11.18.0 under
`target/`. For frontend-only work, use [.nvmrc](.nvmrc) and
[frontend/package.json](frontend/package.json).

```sh
cd frontend
npm ci
npm test
npm run build
```

Use `npm run dev` for the Vite development server. Spring Boot serves the
compiled Vue bundle in the packaged application.

### PostgreSQL integration tests

Set `FACT_TEST_DB_URL` (JDBC), `FACT_TEST_DB_USER` and `FACT_TEST_DB_PASSWORD`
for a dedicated, empty test database with the migrations applied. Run
individual checks from the repository root.

```sh
./mvnw -Dtest=JdbcFactLookupIT test
./mvnw -Dtest=JdbcImpactAnalysisIT test
./mvnw -Dtest=AsyncApiChatIT test
```

## Documentation

ArchMind runs as one Spring Boot process with a [Vue frontend](frontend/src)
and PostgreSQL for facts, evidence, text and vectors. The [backend modules](backend/src/main/java/kz/kazdream/archmind)
communicate in process. [Flyway migrations](backend/src/main/resources/db/migration)
define the schema.

| Task | Guide |
| --- | --- |
| Register services, configure webhooks or discover organizations | [Repository connections and catalog API](docs/catalog.md) |
| Check file exclusions, publication, embeddings or retries | [Indexing and recovery](docs/indexing.md) |
| Check supported languages, contracts, data access and configuration | [Analyzer capabilities](docs/analysis.md) |
| Trace declared HTTP routes through deployment configuration | [Declared environments](docs/environment-analysis.md) |
| Search facts, trace impact, ask questions or generate diagrams | [Queries and REST API](docs/queries.md) |
| Connect an IDE or agent with a read-only token | [MCP setup and tools](docs/queries.md#connect-an-ide-or-agent-over-mcp) |
| Configure a chat model and protect credentials | [LLM settings](docs/llm-settings.md) |
| Monitor the pilot, size workers or restore a backup | [Operator runbook](docs/operations.md) |
| Extend ArchMind and check retrieval behavior | [Engineering guidance](AGENTS.md) and [retrieval evaluation](docs/retrieval-evaluation.md) |

The [original implementation plan](docs/implementation-plan.md) records the
project's early design decisions.

## Internal pilot

Keep the pilot isolated. The built-in sign-in supports a single operator.
Use Gitea or GitLab and start with `ARCHMIND_INDEXING_WORKERS=1`.
Only authorized operators or CI runners inside the company network should
access corporate repositories, configure webhooks, publish images or start
the internal deployment.

The [application image](Dockerfile) runs `/app.jar` and accepts `JAVA_OPTS`.
The local Compose stack and [Dockerfile.local](Dockerfile.local) are for
development. Check `/archmind/actuator/health/liveness` and
`/archmind/actuator/health/readiness` for probes. Prometheus metrics at
`/archmind/actuator/prometheus` require authentication.
