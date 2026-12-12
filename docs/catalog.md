# Repository connections and service catalog

[Local setup](../README.md#run-locally) · [Catalog API](#service-catalog-api) ·
[Webhooks](#push-webhooks) · [Discovery](#organization-discovery)

## Provider configuration

Set the variables for each provider in the ArchMind process environment.
Check the API root before supplying a token. The GitLab default in
[application.yml](../backend/src/main/resources/application.yml) points to an
internal installation. The commented Compose example uses gitlab.com.

| Provider | API root variable | Example API root | Token variable |
| --- | --- | --- | --- |
| GitLab | `ARCHMIND_GITLAB_API_BASE_URL` | `https://gitlab.example.com/api/v4` | `ARCHMIND_GITLAB_ACCESS_TOKEN` |
| GitHub | `ARCHMIND_GITHUB_API_BASE_URL` | `https://api.github.com` | `ARCHMIND_GITHUB_ACCESS_TOKEN` |
| Gitea | `ARCHMIND_GITEA_API_BASE_URL` | `https://gitea.example.com/api/v1` | `ARCHMIND_GITEA_ACCESS_TOKEN` |

Use the instance REST root for GitHub Enterprise, such as
`https://github.example.com/api/v3`. Public GitHub repositories allow anonymous
reads with lower rate limits. Gitea uses `Authorization: token <token>`.

Keep credentials out of the repository. Grant read access to each registered
project and branch. ArchMind validates access on registration and source edits.
Retry after rate limits or temporary provider failures. Correct missing or
mismatched projects and branches before submitting again.

Each provider prefix also accepts `_CONNECT_TIMEOUT` (default `3s`) and
`_READ_TIMEOUT` (GitLab `10s`, GitHub and Gitea `20s`).

## Register and index a service

In **Services**, register the repository and branch, keep the service active
and select **Index**. Wait for the job to reach `COMPLETED` and the catalog to
show `SUCCEEDED` before enabling push webhooks. The first full index establishes
a baseline for incremental updates.

### API example

Paths below are relative to `/archmind` unless shown in full. Sign in with
`POST /api/auth/login` using a JSON object with `username` and `password`.
Send the returned `ARCHMIND_SESSION` cookie on subsequent requests.
`GET /api/auth/session` checks the session and `POST /api/auth/logout` ends it.

Send this example body to `POST /api/services` with `Content-Type: application/json`.
Replace the repository and branch with values accessible to the provider.

```json
{
  "name": "source-service",
  "provider": "GITLAB",
  "repositoryUrl": "https://gitlab.example.com/platform/source-service.git",
  "indexedBranch": "main",
  "active": true
}
```

Use the returned service `id` in `POST /api/services/{id}/reindex`, then
check `GET /api/services/{id}/indexing-jobs` and `GET /api/services/{id}/status`.
ArchMind resolves an omitted numeric `providerProjectId` from the URL and
detects technology from the indexed revision.

## Service catalog API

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

### Groups and source changes

Groups nest up to ten levels through `parentGroupId`. Each group has a unique
path derived from its name and ancestors. Set `groupId` on create or update
to assign a service to one group. Omit it to leave the service ungrouped.
Renaming or moving a group updates all descendant paths in one transaction.
Deleting a group that contains services or subgroups returns `GROUP_NOT_EMPTY`.

In chat, selecting a group adds every active service in its subtree,
including members hidden by the name filter. Clearing a selected group removes
its members. The chat request still contains explicit service IDs, and later
group edits leave past conversations unchanged.

Service names and `(provider, providerProjectId)` pairs must be unique.
The catalog normalizes repository URLs and branch refs. Only successful
publication advances `lastIndexedCommit`. Compare `lastIndexingStatus` with
`latestAttemptStatus` and `latestAttemptCommit` to distinguish the published
revision from a newer attempt.

1. Deactivate the service in a separate request. Changing the provider, project,
   URL or branch while active returns `SOURCE_CHANGE_REQUIRES_DEACTIVATION`.
2. Edit the source. ArchMind retires active files, facts, chunks and embeddings
   and resets the service to `NOT_INDEXED`. Changing the URL creates a new
   repository identity. Changing the branch preserves it. Historical citations
   keep the original URL and evidence.
3. Reactivate the service and complete a full index before relying on its results
   or webhooks.

## Push webhooks

After the first full index, configure a push-only webhook with the provider.
Use a reachable HTTPS URL, TLS verification, JSON and the matching secret.
If the provider cannot reach a local instance, use **Reindex**.

| Provider | Endpoint | Authentication |
| --- | --- | --- |
| GitLab | `POST /archmind/api/gitlab/webhooks/push` | `X-Gitlab-Token` equal to `ARCHMIND_GITLAB_WEBHOOK_SECRET` |
| GitHub | `POST /archmind/api/github/webhooks/push` | `X-Hub-Signature-256` HMAC of the raw body keyed with `ARCHMIND_GITHUB_WEBHOOK_SECRET` |
| Gitea | `POST /archmind/api/gitea/webhooks/push` | `X-Gitea-Signature` (or `X-Hub-Signature-256`) HMAC of the raw body keyed with `ARCHMIND_GITEA_WEBHOOK_SECRET` |

GitLab uses the secret-token field. For GitHub, select **Add webhook**.
For Gitea, select **Add Webhook → Gitea** and set the method to `POST`.
Send a test push and compare the project, branch and commit with the job
in service details.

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

## Organization discovery

Discovery is off by default. The current sign-in adapter supports one explicitly
configured local operator. Use it in an isolated pilot. Repository-wide access
enforcement and production identity integration remain separate work. The
inherited access count shows enabled principals with a grant on the target
group or an ancestor. Discovery grants no access to the provider and a listing
does not establish that a repository is deployed.

1. Configure the Gitea v1 API root and a read-only token for approved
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
[instructions above](#push-webhooks). ArchMind never creates hooks or modifies provider settings.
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
