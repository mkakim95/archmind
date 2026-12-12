# Exploring indexed architecture

[Search](#global-fact-search) · [Impact](#impact-analysis) ·
[Chat](#grounded-chat-api) · [Diagrams](#verified-diagrams) ·
[MCP](#connect-an-ide-or-agent-over-mcp)

API paths are relative to `/archmind`. Use an [authenticated session](catalog.md#api-example)
for the REST API. MCP uses its own bearer token.

## Global fact search

Open **Search** in the header or press **Cmd+K** (**Ctrl+K** on Windows and Linux).
Enter part of an API path, topic, table or service name. Results show the owning
service and any confirmed uses, including reads, writes, producers and consumers.
Use the arrow keys and Enter to open a card, or follow **Source** directly to the
indexed revision. Each example on a fact card has its own source reference.

Search reads PostgreSQL directly and needs no LLM, embeddings or service selection.
It includes active services with a successful index and excludes retired evidence.
Migration V33 enables PostgreSQL's `pg_trgm` extension for substring lookups.

Use `GET /api/facts?q={text}&offset=0` to search and `GET /api/facts/{id}`
to open a result.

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
existing projections from indexed facts.

| Method and path | Purpose |
| --- | --- |
| `GET /api/impact/resolve?serviceId={id}&factId={factId}` | Resolve a fact to impact resources. Repeat `factId` for multiple facts. |
| `GET /api/impact/resources/{resourceId}` | List affected services and the analysis revision. |
| `GET /api/impact/resources/{resourceId}/services/{serviceId}/paths?revision={revision}` | Follow paths for one service at that revision. |

Both listing endpoints accept `cursor` and `limit`.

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
The chat can reopen or share a conversation through `/archmind/#/chat/{sessionId}`.
Opening a shared link requires the same application access as opening chat.
Recent turns can help resolve a reference in a follow-up. The model sees up to
three prior questions (500 characters each) and their answers (1,000 characters
each), limited to turns within the currently selected services. New claims must
cite evidence retrieved for the current question.

New responses include `passages` with the supporting evidence IDs for each
claim. The transcript uses these IDs for numbered Markdown footnotes and
restores the answer and its verified diagram on reload. Legacy messages keep
their original text and source list.

ArchMind validates claims against the current evidence. It rejects unknown
evidence IDs, uncited claims, invented relations and mismatched endpoints or
relation types. For `INSUFFICIENT_DATA`, inspect the indexing diagnostics and
expand **Unconfirmed observations** for up to eight source examples. History
preserves those diagnostics. Provider failures return `503 CHAT_PROVIDER_FAILURE`.

Answered chat responses can include an optional `diagram`. A direct relation
answer constrains it to the retrieved, cited relation IDs. An explicit diagram
question can request an automatic type projection when no relation subset was
retrieved.

### Chat limits

Configure the model in [Settings](llm-settings.md).
`ARCHMIND_CHAT_RETRIEVAL_LIMIT`, `ARCHMIND_CHAT_MAX_CONTEXT_CHARACTERS` and
`ARCHMIND_CHAT_MINIMUM_EVIDENCE_CONFIDENCE` control retrieval and grounding.

Before retrieval, each chat turn consumes one permit from both token buckets.
The default per-client budget is 20 turns per minute and the global budget is
600 per hour per instance. Permits refill evenly over each window. A rejected
request returns HTTP 429, `Retry-After` and `CHAT_RATE_LIMITED` or
`CHAT_QUOTA_EXCEEDED` without a provider call.

The client key is the remote address reported by the servlet container.
Configure trusted proxy forwarding carefully. Each instance holds its own
counters and clears them on restart. Monitor HTTP 429 responses through the
`status` tag of `http.server.requests`. See the `ARCHMIND_CHAT_RATE_LIMIT_*`
[settings](../backend/src/main/resources/application.yml) for both windows
and permit counts. Disable limits only if an upstream component enforces them.

## Hybrid retrieval

The in-process retrieval interface combines supported architecture relations,
the active cross-service interaction projection, PostgreSQL full-text matches,
and pgvector cosine neighbors. SQL applies the selected active-service set
before ranking, results retain repository/commit/file/line evidence, shared
chunks are fused deterministically, and the final context is size-bounded.
Recognizable Kafka/table facts continue to read their existing structured
relations. HTTP direct facts read only the active interaction projection and
return projection availability when it is not ready.

Enable `ARCHMIND_RETRIEVAL_PATHS_ENABLED` only after a full reindex and
projection checks. Flow questions search confirmed paths when at least two
services are selected and every selected frontier is `READY`. Text or semantic
retrieval may choose path seeds, but cannot create an edge. Paths bypass hybrid
candidate fusion, are bounded to six interactions by default (hard maximum
eight), and require at least `0.8` confidence per interaction. Equivalent RU
and EN flow intents use the same generic retrieval mode and ordered path IDs.

See [the retrieval evaluation set](retrieval-evaluation.md) for the
expected exact, semantic, scope-isolation, no-match, and stale-content cases.

## Verified diagrams

`POST /api/diagrams` accepts a question, 1–50 selected service IDs, an
optional `AUTO`, `REST`, `KAFKA`, `DATA`, or `COMBINED` type, and optional stable
node/edge selections. Supplied selections are validated against the complete
verified projection, so unknown or out-of-scope IDs fail with
`INVALID_DIAGRAM_SELECTION` and cannot reach Mermaid output.

Legacy Kafka/data diagrams read supported relations. REST and verified flow
diagrams read only confirmed interactions whose selected services are active,
successfully indexed, projection-`READY`, and backed by every required active
evidence role. Output ordering, node identifiers, escaping, and graph caps are
deterministic. Each returned edge and node carries stable IDs and evidence IDs.
The response also includes all commit-pinned source links. A `READY` query with
no eligible edge returns `204 No Content`. If the projection is unavailable, the
response reports its status. Node and
edge caps are configured by `ARCHMIND_DIAGRAM_MAX_NODES` and
`ARCHMIND_DIAGRAM_MAX_EDGES`.

The UI uses strict Mermaid rendering and checks SVG for executable content.
If rendering fails, the answer and citations remain available.

### System landscape

Open **Map** to explore confirmed interactions across active services. Select a
group to include its subgroups, then narrow the service selection or switch
between Combined, REST, Kafka, and Data. Choose a focus service to follow one
or two service hops in either direction. Each hop passes through a shared
resource. Select a node or arrow with a click, Enter, or Space to inspect its
commit-pinned sources. Choose **Back to map** or press Escape in the sources
panel to return to the same position and zoom level.

Use the zoom buttons or mouse wheel to scale the map, drag or use the arrow
keys to pan, and select **Fit** to reset the view. SVG, PNG, and Mermaid exports
include the whole filtered diagram regardless of the current viewport.

`POST /api/diagrams/landscape` takes `serviceIds` (1–50), an explicit diagram
`type`, an optional `focusServiceId` within the selection, and `depth` (1 or 2,
default 1). All layers use the confirmed service/resource projection. Depth
filtering precedes the diagram limits.

## Connect an IDE or agent over MCP

ArchMind serves read-only tools over stateless Streamable HTTP at
`/archmind/mcp` with the default context path. To enable the endpoint, set
`ARCHMIND_MCP_ENABLED=true`, supply a dedicated `ARCHMIND_MCP_TOKEN` in the
server environment, and restart ArchMind. Generate a token with
`openssl rand -hex 32`. Anyone holding it can query evidence across the
instance's active catalog. Use HTTPS for remote access. To rotate access,
replace the token, restart ArchMind and update the clients.

For Claude Code, export the issued token in the client environment and run
the following command with the URL of your instance.

```sh
claude mcp add --transport http archmind https://archmind.example.com/archmind/mcp \
  --header "Authorization: Bearer ${ARCHMIND_MCP_TOKEN}"
```

For Cursor, add this entry to your user-level `~/.cursor/mcp.json` and make
the token available in Cursor's environment.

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
