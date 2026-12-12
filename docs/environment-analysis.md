# Declared environments

An environment shows the destinations declared by selected source files at published Git revisions. A declaration cannot establish which image is deployed, whether a request ran, or which handler received it. Read the application and deployment commit links separately.

## Operator setup

This feature is disabled by default. Use it only in an isolated installation where the operator can access every selected source. Existing session controls apply. There is no repository-driven enrollment or binding write API.

1. Before registering a deployment repository, add its provider and numeric project ID to `archmind.environment.deployment-sources`. Restart and register the repository through the catalog. Keep this list in place even when disabling environment analysis. A role change quarantines the previous publication and schedules a full refresh for active branches with a known head. Verify the rebuild in Operations.
2. Obtain the registered service and repository UUIDs for both inputs. Set one binding per application service and environment. Give each binding a stable UUID. A deployment repository can support multiple bindings.
3. Enable analysis, restart, and wait for both publications. Select the environment in the application. A missing or replaced input leaves the environment incomplete. Check project IDs, published revisions, and selectors before retrying.

### Example configuration

Replace the example IDs and selectors with operator-approved values. The first Helm root is the chart directory. Additional roots authorize explicit values files. Each cluster must use its own selected paths. The cluster identifier participates in the binding identity and never initiates a cluster connection.

```yaml
archmind:
  environment:
    enabled: true
    deployment-sources:
      - provider: GITHUB
        project-id: 1234
    bindings:
      - id: 10000000-0000-4000-8000-000000000001
        environment: stage
        application-service: 10000000-0000-4000-8000-000000000002
        application-repo: 10000000-0000-4000-8000-000000000003
        deployment-service: 10000000-0000-4000-8000-000000000004
        deployment-repo: 10000000-0000-4000-8000-000000000005
        capability: helm
        selectors:
          application: spring
          applicationRoot: src/main/resources
          profiles: stage
          roots: chart,overrides
          values: overrides/common.yaml,overrides/stage.yaml
          cluster: west
          namespace: stage
          workload: source-service
          container: main
```

## Supported declarations

- Use literal repository-relative paths. Lists are comma separated, without spaces or globs. Each input is limited to 128 selected files, 512 KiB each and 4 MiB total. Each deployment file permits up to 64 documents and 32 nesting levels. YAML aliases and duplicate keys are unsupported.
- For committed manifests set `capability` to `kubernetes`, select files or directories with `roots`, and omit `values`. The adapter selects one Pod, Deployment, StatefulSet, DaemonSet or Job and one container. It reads literal variables, ConfigMap key references and prefixed ConfigMap imports within the namespace. An optional `service` selector checks a Service and named target ports. Unknown imports, ambiguous configuration and Secret references block resolution. No Secrets are fetched.
- Helm requires Chart.yaml and values.yaml. Later scalar map overrides take priority. Only direct whole-value expressions such as `"{{ .Values.base }}"` are supported. Use committed rendered manifests for functions, helpers, conditionals, dependencies, lists, deletions or computed keys. No shell, chart rendering or dependency downloads are involved.
- The Spring adapter requires `application: spring`. It reads application and bootstrap properties or YAML directly under `applicationRoot` (default `src/main/resources`). Explicit profiles apply in list order. Placeholder resolution supports environment values and single-level property references. Conflicts and unsupported overrides yield coverage gaps. A selected container command, argument list or JVM options variable can override file configuration, so these inputs produce an explicit coverage gap. Host variables are never consulted. Destinations retain the HTTP(S) scheme, host and optional port. Paths are omitted. Credentials, query strings and fragments are rejected.

## HTTP journeys

The Spring adapter also reads production Java files under the sibling
`src/main/java` source set. Source and configuration each have the file and
byte limits above. Exceeding the source limit preserves configuration
declarations and reports `SOURCE_LIMIT`. Select one route document per
service. A destination can use an HTTP(S) authority, an `lb://` name or a
simple property reference. Each target needs one exact, case-insensitive
identity from `spring.application.name` or a validated Service binding in
the selected environment. Catalog display names alone cannot prove a match.

A journey contains a confirmation flag, a reason and ordered steps. Each step
has source references, a method and the effective request path. A confirmed
journey also identifies the handler's declared method and path. A candidate
ends where the evidence stops. The map, dependency view, saved answers and
DOT export use the same pinned page. Dashed edges indicate candidates.

## Reading and recovery

`GET /api/environments` lists keys, readiness, bound services and selectable revisions. Use `GET /api/environments/{key}/graph?revision={digest}` or `GET /api/environments/{key}/services/{id}/dependencies?revision={digest}`. Search with `q`, filter direct impact by exact `destination`, and pass `nextCursor` as `cursor` with the same filters and revision. Pages default to 50 and allow up to 200 results. The DOT export contains the displayed page and its evidence.

Scoped chat accepts `DESTINATIONS` for downstream dependencies and
`HTTP_CALLERS` for confirmed callers of the selected service. Optionally
append the exact declared method and path to the latter. For example,
`HTTP_CALLERS GET /api/resources/{id}` selects that handler. On the graph
use `destination=service:<uuid>` with the same method and path as `q`.
Answers contain up to 200 results. Use the dependencies view for larger answers. A saved turn links to the immutable revision and can recover its citations while the inputs remain accessible. Switching scopes starts a new conversation. Scoped requests use structured data only. Repository-wide search and chat remain available in the default scope.

A single worker checks up to 16 environment keys per sweep at a default interval of 30 seconds. Claims expire after five minutes. A changed input, including same-commit reanalysis, invalidates current reads immediately. On HTTP 409 refresh the selection and restart pagination. An unavailable input never falls back to another graph. Superseded revisions without saved turns become eligible for cleanup after 30 days, up to 50 per sweep. Disabling analysis stops refresh and scoped reads together.
