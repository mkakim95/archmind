# ArchMind verification

Run `./mvnw clean verify` from the repository root to build the executable
JAR and run the Java and Vue unit suites. For the frontend alone, run
`npm ci && npm test` from `frontend`.

The Java suite exercises services, analyzers, controllers, adapters and
mappers with local fixtures and in-memory test doubles. Vue component tests
run in jsdom. Neither suite requires a database, containers, an external
model, or a deployed application. The test results cover behavior at those
boundaries. They do not validate PostgreSQL execution, a deployed browser
session, or a production rollout.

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
