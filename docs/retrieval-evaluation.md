# Hybrid retrieval evaluation set

The evaluation fixture uses two active services with deliberately overlapping
topic and code vocabulary. Every run must assert both ranking and evidence
provenance; a text-only answer without repository, immutable commit, file, and
line range is a failure.

| Case | Query | Selected services | Expected result |
| --- | --- | --- | --- |
| Exact topic consumer | `Who consumes resource.changed?` | reporting | Direct `CONSUMES_EVENT`; no embedding call |
| Exact topic producer | `Which service publishes resource.changed?` | source | Direct `PRODUCES_EVENT`; no embedding call |
| Exact table writer | `Who writes application.resources?` | source, reporting | Direct `WRITES_TABLE`, scoped to selected services |
| Exact API | `Which service exposes GET /api/resources/{id}?` | source | Direct `EXPOSES_API` |
| Natural explanation | `Explain how resource changes reach reporting` | source, reporting | Relation plus semantic/text chunks; expected evidence from both services |
| Single-service scope | `resource.changed` | source | No consumer result owned by reporting |
| Multi-service scope | `resource.changed` | source, reporting | Results may include exactly those two services |
| No match | `unknown.fixture.identifier` | source, reporting | Empty result set |
| Changed file | query for removed class/topic | source | Old chunk and relation absent after replacement completes |
| Deleted/renamed file | query for old path content | source | No old vector/text match; renamed file evidence has the new path/commit |
| Dimension guard | persist a two-value vector | any | PostgreSQL rejects the write against `vector(768)` |

The Testcontainers suite covers exact topic lookup, text and semantic ranking,
single-service isolation, stale replacement cleanup, and the dimension guard.
Provider failure unit tests cover bounded transient retry, permanent failure,
and final job completion.
