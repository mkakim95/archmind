# D · Gitea organization discovery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Discover repositories in approved Gitea organizations, review changes and import selected repositories exactly once.

**Architecture:** Introduce an optional source discovery port with a Gitea adapter. Persist scan results separately from the catalog. Use durable import receipts, existing registration validation and pinned indexing jobs.

**Tech Stack:** Java 21, Spring Boot 4.1.0, Spring JDBC, Flyway, PostgreSQL 18 + pgvector 0.8.5, Vue 3, TypeScript, JUnit and Vitest.

**Spec:** [P0 scope, decisions and acceptance tests](../specs/2026-12-12-company-p0.md)

## Global Constraints

- Keep one application, one JAR and PostgreSQL. Follow [AGENTS.md](../../../AGENTS.md).
- Keep capabilities behind adapters. Preserve repository, immutable commit, file and source range throughout. Unknowns stay explicit.
- Apply forward migrations after V36 in plan order. Use local doubles and disposable databases. No company credentials or live writes.
- Paths below use `J/` for `backend/src/main/java/kz/kazdream/archmind/`, `T/` for `backend/src/test/java/kz/kazdream/archmind/`, `M/` for `backend/src/main/resources/db/migration/` and `F/` for `frontend/src/`. Brace lists expand relative to their prefix.
- Run commands from the repository root. Follow the [verification and commit procedure](../specs/2026-12-12-company-p0.md#verification-and-commit-procedure) for every task.

---

## File map and API

- `J/source/` owns listing, pagination, URL construction, provider credentials and error translation. `J/servicecatalog/` owns organization subscriptions, catalog comparison, approval and import receipts. `J/indexing/` owns reconciliation jobs.
- `F/views/ServicesView.vue` exposes an admin discovery screen. Keep existing service groups independent of provider organizations. Only one configured Gitea instance is in scope. No provider-side mutations.
- Endpoints are relative to `/archmind/api/discovery` and require C's administrator permission and audit events. Scheduled scans use explicitly approved subscriptions.

| Method | Route | Behavior |
| --- | --- | --- |
| POST | `/subscriptions` | Configure provider, organization, optional target group, interval and enabled flag |
| PATCH | `/subscriptions/{id}` | Pause or resume a subscription |
| POST | `/subscriptions/{id}/scans` | Queue one read-only scan, return 202 with scan ID |
| GET | `/subscriptions` | Show configured sources, last complete scan and current health |
| GET | `/scans/{id}?offset=0&limit=50` | Page immutable preview rows, scan status, reasons and accessible totals |
| POST | `/scans/{id}/imports` | Accept selected provider project IDs, optional name overrides and an idempotency key. Return 202 with import ID |
| GET | `/imports/{id}` | Show item statuses, service IDs, job IDs and sanitized errors |
| POST | `/imports/{id}/retry` | Retry failed items only, after rechecking rights |

### Task D1 · Implement the first discovery capability

**Files** Create `J/source/application/port/out/RepositoryDiscoveryClient.java`, `J/source/application/RepositoryDiscoveryClients.java`, `J/source/infrastructure/gitea/GiteaOrganizationDiscovery.java` and `T/source/infrastructure/gitea/GiteaOrganizationDiscoveryTest.java`. Modify `J/source/infrastructure/gitea/GiteaClientConfiguration.java`.

**Interfaces** Use the optional port below. Select by declared provider, return a typed unsupported-capability result for others. Reuse the configured Gitea HTTP client with existing timeouts, authorization header, no redirects and error classification. Preserve all existing `SourceRepositoryClient` adapters.

- [ ] Use the `MockRestServiceServer` setup from `RestClientGiteaClientTest`, constructing the discovery client with the bound builder. Test the first page. Run `./mvnw -Dtest=GiteaOrganizationDiscoveryTest test`. Expect the missing port.

```java
server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
    .andRespond(withSuccess("""
      [{"id":41,"full_name":"platform/source-service","default_branch":"main",
        "clone_url":"https://gitea.example.com/platform/source-service.git",
        "archived":false,"empty":false,"fork":false}]
      """, MediaType.APPLICATION_JSON));
assertThat(client.list("platform", null, 50).items().getFirst().projectId()).isEqualTo(41L);
server.verify();
```

- [ ] Define the provider-neutral contract. Treat an absent default branch as unimportable. Preserve the provider ID through renames. Reject missing identity, malformed entries and wrong organization or origin. Never allow an inventory response to set the API base or supply credentials.

```java
public interface RepositoryDiscoveryClient {
    record Entry(long projectId, String fullName, String repositoryUrl, String defaultBranch,
                 boolean archived, boolean empty, boolean fork) {}
    record Page(List<Entry> items, String nextCursor) {}
    SourceProvider provider();
    Page list(String namespace, String cursor, int limit);
}
```

- [ ] Map the [Gitea organization listing](https://github.com/go-gitea/gitea/blob/release/v1.25/templates/swagger/v1_json.tmpl#L3501-L3535) and [pagination conventions](https://docs.gitea.com/development/api-usage/#pagination) behind the adapter. Confirm the deployed version against its generated OpenAPI at pilot time. Use the configured base URL and fixed path. Validate a single organization segment, a positive cursor and a bounded limit.

```java
int page = cursor == null ? 1 : Integer.parseInt(cursor);
var response = http.request(() -> restClient.get()
    .uri(b -> b.pathSegment("orgs", namespace, "repos")
        .queryParam("page", page).queryParam("limit", limit).build())
    .retrieve().toEntity(JsonNode.class),
    SourceFailureType.PROJECT_NOT_FOUND, "list organization repositories");
```

- [ ] Use pagination metadata to determine whether another page exists. Rebuild the request locally. If headers are absent, advance to an empty page, even after a short page. Reject repeated cursors, repeated pages, inconsistent totals and exceeded scan budgets as incomplete. Test multi-page responses with a server cap, 401/403, 404, 429, timeout, malformed JSON and unsupported provider. No token or response body enters logs.
- [ ] Run `./mvnw -Dtest=GiteaOrganizationDiscoveryTest,RestClientGiteaClientTest,GiteaWebhookControllerTest test`. Commit with `feat: discover organization repositories through the Gitea adapter`.

### Task D2 · Persist an inventory without changing the catalog

**Files** Create `M/V41__repository_discovery.sql`, `J/servicecatalog/application/{DiscoveryService,DiscoveryDecision}.java`, `J/servicecatalog/infrastructure/{persistence/JdbcDiscoveryStore,scheduling/DiscoveryScheduler,web/DiscoveryController}.java`, `T/servicecatalog/application/DiscoveryDecisionTest.java`, `T/servicecatalog/infrastructure/persistence/JdbcDiscoveryIT.java`. Modify `backend/src/main/resources/application.yml`.

**Interfaces** `UUID DiscoveryService.scan(UUID subscriptionId)` enqueues work. `boolean DiscoveryService.runOnePage()` persists one page per claim. `DiscoveryDecision.classify(Entry entry, Optional<ServiceCatalogView> existing)` returns an inventory state. Map the first five routes above.

- [ ] Create an inventory with an existing retired project, two new projects, one archive, an empty repository, a fork and a name collision. Fail page two. Expect unchanged service and job counts, an incomplete scan and the former complete preview still available. Run `./mvnw -Dtest=DiscoveryDecisionTest,JdbcDiscoveryIT test`.

```java
var entry = new Entry(41L, "platform/source-service",
    "https://gitea.example.com/platform/source-service.git", "main", false, false, false);
assertThat(DiscoveryDecision.classify(entry, Optional.empty())).isEqualTo(DiscoveryDecision.NEW);
```

- [ ] Persist subscriptions keyed by provider and normalized namespace, with target group FK, enabled, interval and next due time. Persist scan ID, subscription, actor, state, timestamps, cursor, lease, retry time and sanitized failure code. Store metadata keyed by scan ID and project ID. No credentials or file contents. Allow one live scan per subscription.

```sql
CREATE UNIQUE INDEX uq_discovery_scan_running ON discovery_scan(subscription_id)
WHERE state IN ('QUEUED','RUNNING','RETRYABLE');
```

- [ ] Compare provider and numeric ID first, including inactive catalog entries. Flag URL, name or default-branch drift for review. Preserve a deliberately configured branch. Mark forks review-only, empty and archived entries ineligible, and name collisions as requiring an override. Never infer deployability, technology or repository deletion from the listing. A full successful scan may report previously visible repositories as unseen.
- [ ] Keep scheduling off by default. Propose a six-hour scan interval and 50 requested items per page. Use a bounded dedicated scheduler, expire claims and retry transient failures with backoff and provider retry delay. Commit a page and next cursor together. Do no network I/O under a DB lock. Disable import from incomplete, superseded or paused scans. Scan retries must never change registration or access.
- [ ] Repeat both tests including restart, duplicate page and two simultaneous scan requests. Commit with `feat: persist reviewable discovery inventories and scheduled scans`.

### Task D3 · Import approved entries durably and recover missed pushes

**Files** Create `M/V42__discovery_import_receipts.sql`, `J/servicecatalog/application/{DiscoveryImportService,BranchReconciliationService}.java`, `J/servicecatalog/infrastructure/persistence/JdbcImportStore.java`, `T/servicecatalog/infrastructure/persistence/JdbcDiscoveryImportIT.java`, `T/servicecatalog/application/BranchReconciliationServiceTest.java`. Modify `J/servicecatalog/infrastructure/{web/DiscoveryController,scheduling/DiscoveryScheduler}.java`, `J/servicecatalog/application/ServiceCatalogService.java`, `J/indexing/application/IncrementalIndexingScheduler.java`.

**Interfaces** `UUID DiscoveryImportService.submit(UUID scanId, Map<Long,String> selectedNames, String idempotencyKey)` stores selected IDs and approved names. `boolean DiscoveryImportService.runOneItem()` advances one durable item. Use the existing `ServiceCatalogUseCase.register(RegisterServiceCommand)`, `CatalogLookup.findService(UUID)` and `ManualFullReindexPort.request(CatalogServiceReference)`.

- [ ] Submit twice and simulate restart after registration but before enqueue. Verify one catalog service, one FULL job and the same receipt. Run `./mvnw -Dtest=JdbcDiscoveryImportIT,BranchReconciliationServiceTest test`.

```java
var selected = Map.of(41L, "source-service");
UUID receipt = imports.submit(scanId, selected, "batch-01");
assertThat(imports.submit(scanId, selected, "batch-01")).isEqualTo(receipt);
```

- [ ] Persist the initiating principal, scan, idempotency key, canonical request hash and item records keyed by import and project. Return the same result for identical requests and 409 for a changed payload under the same key. Recheck admin rights, complete scan, group, current project identity and branch eligibility before registration. Input URLs and credentials are never accepted from this form.
- [ ] Reserve each item, validate its source outside the transaction, then atomically register using the existing catalog writer and save the service ID with state REGISTERED. Extract internal methods `ValidatedRegistration validateRegistration(RegisterServiceCommand command)` and `ServiceCatalogView registerValidated(ValidatedRegistration validated)` on ServiceCatalogService. Make the immutable validated value carry the normalized command and canonical provider identity. Recheck uniqueness and group membership inside the write transaction. Use Spring TransactionTemplate and `JdbcImportStore.recordRegistration(UUID itemId, UUID serviceId)` on that transaction. Preserve manual registration behavior. Resume at REGISTERED after interruption. Handle provider/project uniqueness races by checking the existing record without claiming another import's or a manual entry as newly created.

```java
var command = new RegisterServiceCommand(approvedName, provider.name(),
    entry.repositoryUrl(), entry.projectId(), entry.defaultBranch(), targetGroupId, true);
// Split the existing register operation so provider validation precedes the transaction.
var validated = catalog.validateRegistration(command);
transactions.executeWithoutResult(tx -> {
    var service = catalog.registerValidated(validated);
    store.recordRegistration(itemId, service.id());
});
```

- [ ] Request the initial pinned full index and save the job ID as QUEUED. If the response is lost, first recover a matching previously accepted job. Add a unique initial request ID per item and persist its job ID in the same transaction as job acceptance. A replay of that ID returns the original receipt before invoking the manual requeue path. Never reopen a completed successful initial job just because a receipt was lost. Show progress from the actual job. Report failures per item. Retrying must preserve inactive entries, name overrides and existing group or branch choices.
- [ ] Schedule a bounded, independently pausable head check for active catalog branches using `SourceRepositoryClient.getBranch`. Include manual registrations. Propose a jittered 15-minute interval, adjustable to provider capacity. Skip if current or a viable chain is in flight. For a missing predecessor, branch rewrite or stalled gap, resample the head and use the guarded full reconciliation path. Recheck publication under the branch lock. Treat lost access as an operational alert. Never delete, switch branches or infer archive on failure.
- [ ] Verify duplicate webhook during import, missing event A→B followed by B→C, drift back to a previously indexed SHA, interrupted enqueue and revoked access. Rerun both tests. Commit with `feat: import reviewed repositories and repair missed updates`.

### Task D4 · Deliver an administrator review screen

**Files** Create `F/{api/discovery.ts,views/DiscoveryView.vue,__tests__/DiscoveryView.spec.ts}`. Modify `F/{api/types.ts,router/index.ts,views/ServicesView.vue,i18n/index.ts}` and `README.md`.

**Interfaces** Consume the routes above through the existing HTTP wrapper. Poll only while work is active with `F/composables/useBoundedPoll.ts`.

- [ ] Test a paged scan, an incomplete scan, an archived entry and a selected eligible repository. Run `npm --prefix frontend test -- DiscoveryView`. Expect the missing screen.

```ts
expect(wrapper.get('[data-test="import-selected"]').attributes('disabled')).toBeDefined()
expect(wrapper.findAll('input[type=checkbox]:checked')).toHaveLength(0)
```

- [ ] Display scan time, errors, project names, branches, status reasons, inherited group access and count selected across pages. Require explicit selection. Render errors and retries per item. Disable actions for stale previews, lost permissions or active submissions. Persist one key across network retries of an unchanged selection.

```ts
const canImport = computed(() => isAdmin.value && scan.value?.state === 'COMPLETE'
  && !submitting.value && selected.value.size > 0 && conflicts.value.length === 0)
```

- [ ] Provide English and Russian copy. Document setup of the existing Gitea API base, read-only credentials, scan controls and independently configured webhooks. Explain that catalog discovery does not grant repository access or prove a service is deployed.
- [ ] Run `npm --prefix frontend test -- DiscoveryView ServicesView`, `npm --prefix frontend run build` and the spec's verification suite. Commit with `feat: review and monitor repository imports in the catalog`.
