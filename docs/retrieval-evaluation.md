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

The cases above describe expected retrieval behavior. Unit tests cover intent,
ranking, scope, grounding, and provider failures with test doubles. PostgreSQL
query plans, persisted vectors, and constraint enforcement are outside the
unit suite.

## Declared HTTP journey fixture

Run `JdbcHttpJourneyIT` on an isolated migrated database and
`HttpJourneyResolverTest` for bounded traversal. Score a confirmation only
when the ordered services, method, effective path and handler agree. Require
source ranges for the caller, selected binding, predicates, transformation and
handler. The structured environment query has no model or embedding dependency.

| Reviewed revision in JdbcHttpJourneyIT | Expected and observed result |
| --- | --- |
| Initial GET through one gateway | Confirmed with the leading segment removed |
| Deployment target changed to an unknown service | Candidate with an unknown target |
| Deployment target restored at a new SHA | Confirmed with the same application sources |
| Gateway predicate changed to POST | Candidate with no matching route |

These four synthetic revisions produced two true positives, two true negatives,
zero false positives and zero false negatives. Precision and recall were both
2/2 on this fixture. The restored revision repeats the initial path. These
counts do not estimate accuracy on company repositories.

Additional controls cover missing and competing handlers, duplicate identities,
overlapping routes, cycles, the six-transition limit, unsupported clients and
OpenAPI-only inputs. `JdbcIncrementalParityIT` compares a configuration-only
change against a clean rebuild. `HttpJourney.spec.ts` checks citation links,
candidate reasons and the direction of exported edges.
