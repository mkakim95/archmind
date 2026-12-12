# P1-B · Environment-specific dependencies Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Resolve which destination a service is configured to call in each environment using versioned application and deployment repositories.

**Architecture:** Keep P0's repository facts and default graph intact. Build separately versioned environment projections from explicitly associated, published inputs. Kubernetes, Helm and Spring behavior stays inside capability adapters.

**Tech Stack:** Java 21, Spring Boot 4.1.0, Spring JDBC, Flyway, PostgreSQL 18 + pgvector, Vue 3, TypeScript, JUnit and Vitest.

**Spec:** [P1 rollout and acceptance](../specs/2026-12-12-company-p1.md)

## Global Constraints

- Follow [AGENTS.md](../../../AGENTS.md). One application and database. Isolate provider and analyzer capabilities. Preserve immutable source ranges and distinguish incomplete evidence.
- P0-C remains deferred. Reuse existing operator controls in an isolated pilot. No new identity system, production access or live company calls.
- Paths use `J/` for `backend/src/main/java/kz/kazdream/archmind/`, `T/` for `backend/src/test/java/kz/kazdream/archmind/`, `F/` for `frontend/src/` and `M/` for `backend/src/main/resources/db/migration/`. Brace lists expand relative to the prefix.
- Run from the repository root. Apply the [test and commit procedure](../specs/2026-12-12-company-p1.md#test-and-commit-procedure) to each task. Migration numbers assume P0-D ends at V42. Rebase unapplied numbers onto the actual Flyway head.

---

## File map and example

`J/environment/` owns bindings, input revision sets, refresh work and scoped reads. `J/analysis/deployment/` contributes only safe declarations. `J/analysis/java/` consumes them using Spring rules. Use the existing provider clients for immutable reads. A binding does not constitute proof that a commit is deployed.

**Example fixture** A consumer at commit A references a property that points to an environment variable. A deployment repository at B has two workloads with the same variable name. Only the selected container in the selected namespace contributes. A values-only change at C must replace the destination for that environment alone. Every derived result carries both source revisions, line ranges and adapter versions.

### B1 · Define an explicit binding and input identity

**Files** Create `M/V44__environment_bindings.sql`, `J/environment/{domain/Binding,domain/InputRevision,application/BindingResolver,infrastructure/persistence/JdbcBindingStore,infrastructure/EnvironmentProperties}.java`, `T/environment/application/BindingResolverTest.java` and `T/environment/infrastructure/JdbcBindingIT.java`. Modify `backend/src/main/resources/application.yml`.

**Interface** `List<InputRevision> BindingResolver.resolve(Binding binding)` resolves registered active sources with published revisions. Configure bindings in operator-managed application configuration, disabled by default. No repository can enroll another repository. No new write API.

- [ ] Test two environments, a shared deployment repository, moved repository, same SHA reanalysis and absent input. Run `./mvnw -Dtest=BindingResolverTest,JdbcBindingIT test`. Expect missing contracts.

```java
var a = new InputRevision(repo, branch, "a".repeat(40), 1L);
var b = new InputRevision(repo, branch, a.commitSha(), 2L);
assertThat(a).isNotEqualTo(b);
```

- [ ] Persist a binding UUID, environment key, application service and repository IDs, deployment service and repository IDs, capability ID, bounded selector document and configuration digest. Make the application service and environment unique for the first release. Permit one deployment repository to support many bindings. Use explicit repository FKs and invalidate on replacement. The selector document is validated by its adapter.

```java
public record InputRevision(UUID repositoryId, UUID branchId, String commitSha, long generation) {}
public record Binding(UUID id, String environment, UUID applicationService, UUID applicationRepo,
                      UUID deploymentService, UUID deploymentRepo, String capability,
                      Map<String, String> selectors) {}
```

- [ ] Validate an operator-supplied environment key, selected file roots, ordered values file paths, cluster identifier, namespace, workload, container and optional profile list. Reject absolute paths, traversal, globs outside approved roots, unregistered sources and duplicate selections. Never guess a binding from repository, image or service names. Persist IDs and a canonical digest, not arbitrary configuration contents.
- [ ] Read `published_service_revision` joined to `indexed_commit`. Keep both branch and generation. An unavailable input yields explicit incomplete coverage. Restrict fixture deployments to separately approved sources. Ensure their deployment declarations cannot contaminate application-only configuration or be presented as independent running services. Recheck the two suites. Commit `feat: declare revision-pinned environment inputs`.

### B2 · Extract safe workload and chart configuration

**Files** Create `J/environment/application/port/out/DeploymentAnalyzer.java`, `J/analysis/deployment/{KubernetesAnalyzer,HelmValuesAnalyzer}.java`, `T/analysis/deployment/{KubernetesAnalyzerTest,HelmValuesAnalyzerTest}.java` and fixtures in `backend/src/test/resources/analysis/deployment/`. Modify `J/analysis/java/{SpringConfigurationFileAnalyzer,ConfigurationSecurity}.java` and `J/indexing/application/AnalyzerPipeline.java` for explicit deployment-only source policy.

**Interface** `DeploymentAnalyzer.read(Binding binding, List<IndexingFileInput> files)` returns `Result(List<AnalysisContribution> declarations, List<String> diagnostics)`. Pass a bounded set of selected files only. Retain all origins for joint claims. Keep raw values out of logs, vectors, chat and diagnostics.

- [ ] Build fixtures with two namespaces, a sidecar, conflicting ConfigMaps, envFrom prefix, secret references, an ordered override and an unsupported template. Run `./mvnw -Dtest=KubernetesAnalyzerTest,HelmValuesAnalyzerTest test`. Expect missing adapters.

```java
var result = new KubernetesAnalyzer().read(binding, files);
assertThat(result.declarations()).extracting(AnalysisContribution::key)
    .contains("RESOURCE_BASE_URL").doesNotContain("API_TOKEN");
assertThat(result.toString()).doesNotContain("synthetic-private-value");
```

- [ ] Add a role in the indexing policy for repositories explicitly marked deployment-only. For first enrollment, set the role before scheduling the initial job using an explicit provider/project binding. Keep unclassified deployment inputs out of automatic imports. Apply before generic chunking and Spring configuration collection, including same-SHA forced refresh on policy changes. Retain eligible file metadata and source coordinates. Exclude these repositories from normal service topology and text/vector retrieval. Quarantine previous unfiltered output until rebuilt. Preserve ordinary source behavior for unbound repositories.
- [ ] Parse inert YAML documents with byte, document, nesting and alias bounds. Select workload and container exactly. Resolve literal env, configMapKeyRef and ConfigMap envFrom in the selected cluster and namespace. Record workload reference plus definition origins. Use Service selectors and named ports only when they identify an unambiguous application binding. Secrets, secretKeyRef and unresolved references block fallback for the affected key. Ignore unrelated containers.
- [ ] Prefer committed rendered manifests for complex charts. For raw Helm support only explicit Chart roots, defaults and ordered overrides for scalar map leaves referenced by direct template expressions. Handle a quoted direct lookup through a restricted tokenizer. Mark any conditional, include, function, list merge, deletion or computed path affecting the result unsupported. No template execution, shell commands, dependency downloads or cluster access.

```java
public interface DeploymentAnalyzer {
    record Result(List<AnalysisContribution> declarations, List<String> diagnostics) {}
    String capability();
    Result read(Binding binding, List<IndexingFileInput> files);
}
```

- [ ] For each winning value attach both template location and selected values origin. Missing competing sources remain unresolved. Do not discard duplicate declarations by traversal order. Verify multi-document ranges, absent maps, namespace separation, ambiguous aliases and absence of sensitive literals across serialized output. Check [ConfigMap input forms](https://kubernetes.io/docs/concepts/configuration/configmap/) and [Helm value precedence](https://helm.sh/docs/chart_template_guide/values_files/) against fixtures. Repeat tests plus `SpringConfigurationFileAnalyzerTest`. Commit `feat: extract scoped deployment declarations without executing charts`.

### B3 · Publish a coherent environment graph

**Files** Create `M/V45__environment_projection.sql`, `J/environment/{application/EnvironmentRefresh,application/EnvironmentProjection,infrastructure/persistence/JdbcEnvironmentStore,infrastructure/EnvironmentScheduler}.java`, `J/analysis/java/SpringEnvironmentResolver.java` and `T/environment/infrastructure/JdbcEnvironmentProjectionIT.java`. Reuse `J/indexing/domain/analysis/{AnalysisInput,AnalyzedEvidence}.java` and `J/source/application/port/in/SourceSnapshotDataPort.java`.

**Interfaces** `boolean EnvironmentRefresh.runOne()` claims one environment. `EnvironmentProjection` contains a revision digest, normalized facts, transitions, per-claim origins and coverage reasons. The HTTP adapter from C contributes calls and routes. Use a fixture adapter to verify publication independently.

- [ ] Simulate an application-only change, deployment-only change, stale calculation and a same-SHA generation change. Run `./mvnw -Dtest=JdbcEnvironmentProjectionIT test` before implementation. Assert a missing input cannot silently reuse the default graph.
- [ ] Create a unique work row per environment with requested digest, claim token, lease, attempts and retry time. Store immutable revisions, normalized facts, edges and required origin links under that revision, with one current pointer per environment. FK each source to its original repository and commit. Persist only safe derived facts and ranges. Never attach cross-repository evidence through P0's same-repository `linkOrigins` join.
- [ ] Hash all sorted input identities, selectors and analyzer versions with length delimiters. A bounded scheduled sweep compares digests and enqueues changed environments. Snapshot each published input at its exact SHA outside DB locks. Build service-local contexts independently. Use the Spring adapter for explicit profiles and safe placeholder substitution. A conflicting or unmodeled override stays ambiguous. Never read the host environment or share configuration maps across services.

```java
StringBuilder material = new StringBuilder();
AnalysisInput.append(material, environment, bindingDigest, contractVersion);
for (InputRevision r : orderedInputs) {
    AnalysisInput.append(material, r.repositoryId().toString(), r.branchId().toString(),
        r.commitSha(), Long.toString(r.generation()));
}
String revision = ContentDigest.sha256(material.toString());
```

- [ ] Stage by claim token. Lock input catalog rows in stable order, compare every generation, binding digest and claim, then switch the pointer in one transaction. Discard stale work. On reads verify current inputs again, even before the next sweep. A retired source immediately hides its derived content. Return pending or incomplete coverage without substituting another environment. Bound environment refresh to one worker initially and use D2’s shared provider budget once available. Retain cited historical revisions. Evict uncited superseded data under a documented retention policy.
- [ ] Test a change in only one environment's selected files. A shared repository SHA may refresh both digests, but unrelated destinations and supporting content must stay identical. Verify cancellation, disabled capability and zero changes to P0's global projection. Repeat the IT plus `JdbcIncrementalParityIT,JdbcProjectionPublicationIT`. Commit `feat: publish environment graphs with multi-repository evidence`.

### B4 · Let users select and verify an environment

**Files** Create `J/environment/{application/EnvironmentQuery,infrastructure/web/EnvironmentController}.java`, `F/{api/environments.ts,components/EnvironmentPicker.vue,__tests__/EnvironmentPicker.spec.ts}` and `docs/environment-analysis.md`. Modify `J/impact/application/ImpactAnalysis.java`, `J/diagram/application/DiagramCommand.java`, `J/retrieval/application/HybridRetrievalService.java`, `J/chat/application/{ChatCommand,GroundedChatService}.java`, `F/views/{ServiceDependenciesView,ImpactAnalysisView,LandscapeView,ChatView}.vue` and `F/i18n/index.ts`.

**Interface** `GET /api/environments` lists keys and readiness. `GET /api/environments/{key}/services/{id}/dependencies` returns a revision with each result. Optional `environment` and `revision` must travel together through environment-aware fact, graph and chat requests. No parameters preserve default behavior.

- [ ] Test that switching scopes discards an old in-flight response. Run `npm --prefix frontend test -- EnvironmentPicker`. Expect missing controls.

```ts
expect(wrapper.text()).toContain('Declared configuration')
expect(wrapper.text()).not.toContain('Running in production')
```

- [ ] Carry the selection through URLs, pagination, diagram exports and citations. Keep default search explicitly repository-wide until an environment is supplied. Use a separate revision-scoped lookup for selected environments. Bind environment chat turns and retained origin references to the revision through V45. Start a new conversation on scope change. Do not use generic text/vector results to assert environment-specific facts. Explicitly reject unsupported question types or unavailable revision persistence.
- [ ] Protect cursors and requests against mixed revisions. Return 409 on changed selection, show a refresh action and leave the previous view clearly marked. Render per-hop evidence with `SourceLinkPort.create` and show missing bindings as coverage gaps.

```ts
const sameScope = (a: { environment: string, revision: string },
                   b: { environment: string, revision: string }) =>
  a.environment === b.environment && a.revision === b.revision
```

- [ ] Add `T/environment/infrastructure/EnvironmentQueryIT.java` for stale revisions, citation recovery and default-mode parity. Run `./mvnw -Dtest=EnvironmentQueryIT,JdbcRetrievalSnapshotIT,JdbcImpactAnalysisIT test` and repeat frontend tests. Document supported inputs and the difference between declaration and runtime. Commit `feat: browse a single declared environment revision`.
