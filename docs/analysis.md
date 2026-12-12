# Analyzer capabilities

ArchMind extracts facts from a specific repository revision. Each adapter
defines what it can verify. See [indexing](indexing.md) for file selection,
publication and cross-service linking.

## Repository technology detection

After a successful index, the catalog reports the primary language, primary
framework, framework version and build tool inferred from repository files.
Ties, incomplete legacy baselines, conflicting versions and unsupported
declarations leave the corresponding property unset. Each summary identifies
the detector, commit, file and source lines where available.

Adapters recognize common source languages and inspect Maven and Gradle
manifests for Spring Boot. Build scripts are never
executed, POM external entities are disabled, and unresolved Gradle version
catalog aliases remain unsupported until a repository-level adapter can prove
their cross-file relationship.

## HTTP endpoints and clients

### Java and Spring

The analyzer uses JavaParser to combine Spring class and method mappings.
It records controller code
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
Only one unambiguous match becomes confirmed caller/exposure interactions.
Dynamic, ambiguous, and currently unmatched calls remain available for later
reconciliation without entering verified paths.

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

### OpenAPI and Swagger

ArchMind reads OpenAPI 3.x and Swagger 2.x documents in YAML or JSON.
It recognizes `openapi` or `swagger` in the filename or a top-level version
marker. Operation symbols, schema types and endpoint facts keep their own
evidence so discrepancies between code and contract remain visible.

### Declared HTTP journeys

After upgrading, run a full reindex of application repositories. Linking
contract 3 requires fresh facts. Flyway V46 adds ordered journeys and saves
the question used for each environment turn. Select a [declared environment](environment-analysis.md)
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

## Events and data access

The event/data analyzer recognizes Spring `KafkaTemplate`/`KafkaOperations`,
Kafka client `Producer`/`ProducerRecord`, and `@KafkaListener`. Static topics,
consumer groups, and event types produce normalized `KAFKA_TOPIC`,
`KAFKA_EVENT`, `PRODUCES_EVENT`, and `CONSUMES_EVENT` facts. Topic patterns,
method parameters, and unresolved expressions remain lower-confidence code
observations and never create verified topic relations.

The Kafka adapter derives a secret-free namespace hash from an unambiguous
bootstrap-server list with explicit ports. Missing ports or conflicting
Spring profiles leave the namespace unknown. Linking uses the stored topic
node and namespace attribute.

Explicit JPA `@Table` mappings and `JpaRepository`/`CrudRepository` ownership
produce table and CRUD evidence. Persistent Entity fields contribute a
structured table definition. Explicit `@Column`/`@JoinColumn` names and
`columnDefinition` values are retained, while Java types remain labeled as
Java types and physical names controlled by a runtime naming strategy remain
unverified. Entities without `@Table` remain unresolved. Static native
`@Query` SQL and AST-confirmed Spring JDBC calls recognize
`SELECT`/`INSERT`/`UPDATE`/`DELETE` tables. Dynamic formatted table names remain
observations. PostgreSQL is confirmed from the main JDBC URL, while
ClickHouse is confirmed from ClickHouse-qualified clients/configuration. The
database capability hashes the sanitized database family, host, effective
driver port, and database. A table is eligible for a confirmed cross-service
interaction only when SQL, JPA or DDL specifies its schema. An unqualified
name depends on the runtime `search_path` and remains at most `PROBABLE`.

The analyzer resolves fields across the compilation unit and local variables
within their declaring method. Separate methods can safely reuse a variable
name such as `sql`.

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
stored with their evidence and selected only from active sources. Retiring a
DDL safely falls back to an active Entity mapping or reports the structure as
unavailable. Repositories without schema files are unaffected.

The SQL structure view shows a single supported `CREATE TABLE` declaration.
`ALTER TABLE` can contribute foreign keys. The analyzer does not replay
migrations to infer subsequent column additions, removals, renames or type
changes.

## Configuration

`application.yml`, `application.yaml`, and `application.properties` contribute
non-secret repository context for placeholders, `@Value`, and
`@ConfigurationProperties`. Existing Kubernetes ConfigMaps and non-secret
environment values may refine that context. Kubernetes Secret documents are
ignored and ArchMind adds no deployment manifests. Password/token/key-like
values are redacted, resolved process environment variables are never read,
and configuration-like files are not copied verbatim into searchable chunks.
Safe context is persisted and reloaded for later incremental Java-only
changes. Ambiguous values are excluded.
