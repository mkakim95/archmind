# P1-E · Service ownership Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Show the team responsible for a component and the source of that assignment in the catalog and impact reports.

**Architecture:** Use one optional repository descriptor as the first ownership adapter. Publish assignments as evidence-backed service metadata. Ownership is independent of grants, team membership and Gitea organization structure.

**Tech Stack:** Java 21, Spring Boot 4.1.0, Spring JDBC, Flyway, PostgreSQL 18 + pgvector, Vue 3, TypeScript, JUnit and Vitest.

**Spec:** [P1 rollout and acceptance](../specs/2026-12-12-company-p1.md)

## Global Constraints

- Follow [AGENTS.md](../../../AGENTS.md). One application and database. Isolate provider and analyzer capabilities. Preserve immutable source ranges and distinguish incomplete evidence.
- P0-C remains deferred. Reuse existing operator controls in an isolated pilot. No new identity system, production access or live company calls.
- Paths use `J/` for `backend/src/main/java/kz/kazdream/archmind/`, `T/` for `backend/src/test/java/kz/kazdream/archmind/`, `F/` for `frontend/src/` and `M/` for `backend/src/main/resources/db/migration/`. Brace lists expand relative to the prefix.
- Run from the repository root. Apply the [test and commit procedure](../specs/2026-12-12-company-p1.md#test-and-commit-procedure) to each task. Migration numbers assume P0-D ends at V42. Rebase unapplied numbers onto the actual Flyway head.

---

## File map and input decision

`J/analysis/ownership/` interprets a deliberately small versioned format. `J/servicecatalog/` reads published metadata in batches. `F/` displays owners and filters. This is a proposed convention, individually optional. An existing organization descriptor can later supply the same contract. A service without evidence remains unassigned.

### E1 · Parse ownership without changing unrelated repositories

**Files** Create `J/analysis/ownership/OwnershipFileAnalyzer.java`, `T/analysis/ownership/OwnershipFileAnalyzerTest.java` and `backend/src/test/resources/analysis/ownership/archmind.yaml`. Document the format in `docs/service-ownership.md`.

**Interface** Implement `FileAnalyzer` for an explicitly enabled repository-relative path, default `.archmind/ownership.yaml`. Use the ordinary `FileAnalysisResult` and `AnalyzedEvidence` contracts. Emit one `NodeType.SERVICE` metadata observation with kind `SERVICE_OWNERSHIP`. Distinguish team keys from service IDs.

```yaml
version: 1
team: platform
displayName: Platform Team
runbook: https://docs.example.com/platform/runbook
```

- [ ] Test exact path matching, disabled capability, valid declaration and absent file. Run `./mvnw -Dtest=OwnershipFileAnalyzerTest test`. Expect the adapter to be missing.

```java
var result = analyzer.analyze(file);
assertThat(result.nodes()).singleElement().satisfies(node -> {
    assertThat(node.type()).isEqualTo(NodeType.SERVICE);
    assertThat(node.attributesJson()).contains("SERVICE_OWNERSHIP", "platform");
    assertThat(node.evidence().startLine()).isEqualTo(2);
});
assertThat(result.chunks()).isEmpty();
```

- [ ] Parse inert YAML using bounded safe loading and node marks. Require version 1, one stable team key and a plain-text display name. Reject duplicate keys, multiple documents and unsupported versions with safe diagnostics and no assignment. Allow one optional credential-free HTTPS runbook on an approved origin. Do not fetch it. Cover the full range of claimed fields. Avoid arbitrary map serialization.

```java
boolean supported = enabled && configuredPath.equals(file.path());
boolean validTeam = team != null && team.matches("[a-z0-9][a-z0-9._-]{0,79}");
```

- [ ] Ensure a malformed replacement supersedes the old assignment with a visible invalid state. A missing declaration retires ownership. No inferred owner from recent committers, group names or URL fragments. Keep the descriptor out of raw chunks. Include the configured input path and policy version in invalidation. Verify path changes trigger a bounded rebuild and no work on unsupported repositories when disabled.
- [ ] Repeat the suite with duplicate declarations, unsupported version, malicious links and a repository containing only an OpenAPI document. Assert unchanged architecture links, no invented owner and no automatic group or grant writes. Commit `feat: index optional source-backed ownership declarations`.

### E2 · Resolve owners from published evidence

**Files** Create `J/servicecatalog/application/port/out/OwnershipLookup.java`, `J/servicecatalog/infrastructure/persistence/JdbcOwnershipLookup.java`, `T/servicecatalog/infrastructure/persistence/JdbcOwnershipIT.java`. Modify `J/servicecatalog/application/{ServiceCatalogView,ServiceCatalogService}.java`, `J/impact/application/ImpactAnalysis.java` and `J/servicecatalog/infrastructure/web/ServiceCatalogController.java`.

**Interface** `Map<UUID,Ownership> find(Set<UUID> serviceIds)`. Return a state, optional team key, display name, approved runbook and source link. Add an optional `ownership` field to service views and impact rows. Preserve current list contracts. Provide optional team and unassigned filters.

- [ ] Seed two services assigned to one team and a third unassigned. Publish a team rename, fail a later job, delete the descriptor, disable a service and replace a repository. Run `./mvnw -Dtest=JdbcOwnershipIT test`. Check only the current published assignment appears.

```java
assertThat(owners.find(Set.of(id)).get(id).team()).isEqualTo("platform");
assertThat(owners.find(Set.of())).isEmpty();
```

- [ ] Load metadata for the selected IDs using `supported_architecture_node`, active node evidence and `published_service_revision`. Use the evidence's original SHA and file range through `SourceLinkPort.create`. Extend the existing catalog batch pattern. Keep absent and ambiguous assignments explicit.

```sql
SELECT n.service_id, n.id, n.attributes
FROM supported_architecture_node n
JOIN published_service_revision p ON p.service_id = n.service_id
WHERE n.service_id IN (:ids) AND n.node_type = 'SERVICE'
  AND n.attributes->>'kind' = 'SERVICE_OWNERSHIP'
```

- [ ] Bind displayed ownership to the revision of an impact report. Mark an old report stale if the assignment changed. Keep ownership out of reachability calculations and confidence scoring. Verify no added per-service queries, ordinary retrieval can cite the team declaration and no model access is necessary for a direct owner lookup.
- [ ] Run `./mvnw -Dtest=JdbcOwnershipIT,JdbcFactLookupIT,JdbcImpactAnalysisIT,ServiceCatalogControllerTest test`. Commit `feat: add current owner evidence to catalog and impact results`.

### E3 · Show responsible teams in everyday workflows

**Files** Create `F/{components/ServiceOwner.vue,__tests__/ServiceOwner.spec.ts}`. Modify `F/{api/types.ts,api/catalog.ts,views/ServicesView.vue,views/ServiceDetailsView.vue,components/ImpactServiceRow.vue,i18n/index.ts}`, `docs/service-ownership.md` and `README.md`.

**Interface** `ServiceOwner` accepts the optional API field. Default absent fields to “Unassigned”. Show a traceable source link for an assigned team and separate invalid or conflicting states.

- [ ] Test a missing owner, a valid owner and a conflicting declaration. Run `npm --prefix frontend test -- ServiceOwner` before rendering the new component.

```ts
expect(wrapper.get('[data-test="owner"]').text()).toContain('Platform Team')
expect(wrapper.get('[data-test="owner-source"]').attributes('href')).toContain(commitSha)
```

- [ ] Add team filters, a count of impacted teams and an unassigned list. Deduplicate by team key within the returned scope. Keep candidate and verified impacts distinct. Render plain text and only validated links.

```ts
const teams = new Set(rows.flatMap(row => row.ownership?.state === 'ASSIGNED'
  && row.ownership.team ? [row.ownership.team] : []))
```

- [ ] Verify English and Russian labels, keyboard navigation, links, mixed old/new API data, group filters and no contacts or notifications sent. Document adoption by adding a descriptor to a neutral fixture and the rollback by removal. Run `npm --prefix frontend test -- ServiceOwner ServicesView ServiceDetailsView ImpactAnalysis` and `npm --prefix frontend run build`. Commit `feat: surface service owners in catalog and impact views`.
