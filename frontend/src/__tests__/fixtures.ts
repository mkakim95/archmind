import type {
  CatalogService,
  Evidence,
  IndexingJob,
  ServiceGroup,
  VerifiedDiagram,
} from '@/api/types'

export function serviceGroup(overrides: Partial<ServiceGroup> = {}): ServiceGroup {
  const path = overrides.path ?? 'platform'
  return {
    id: path,
    parentGroupId: null,
    name: 'Platform',
    slug: path.slice(path.lastIndexOf('/') + 1),
    path,
    depth: path.split('/').length - 1,
    serviceCount: 0,
    createdAt: '2026-07-20T08:00:00Z',
    updatedAt: '2026-07-20T08:00:00Z',
    ...overrides,
  }
}

export function catalogService(overrides: Partial<CatalogService> = {}): CatalogService {
  return {
    id: 'orders',
    name: 'Orders',
    provider: 'GITLAB',
    repositoryUrl: 'https://gitlab.example.com/platform/orders.git',
    providerProjectId: 101,
    indexedBranch: 'main',
    groupId: null,
    groupPath: null,
    language: 'Java',
    framework: 'Spring Boot',
    frameworkVersion: '3.5.4',
    buildTool: 'Maven',
    active: true,
    automaticIndexingAvailable: true,
    lastIndexedCommit: '0123456789abcdef',
    lastIndexingStatus: 'SUCCEEDED',
    createdAt: '2026-07-20T08:00:00Z',
    updatedAt: '2026-07-21T09:30:00Z',
    ...overrides,
  }
}

export function sourceEvidence(overrides: Partial<Evidence> = {}): Evidence {
  return {
    id: 'evidence-1',
    repositoryId: 'orders',
    repository: 'platform/orders',
    filePath: 'src/main/java/OrdersController.java',
    startLine: 41,
    endLine: 47,
    commitSha: 'abcdef1234567890',
    analyzer: 'spring-rest',
    confidence: 0.96,
    url: 'https://gitlab.example.com/platform/orders/-/blob/abcdef1234567890/src/main/java/OrdersController.java#L41-47',
    ...overrides,
  }
}

export function indexingJob(overrides: Partial<IndexingJob> = {}): IndexingJob {
  return {
    id: 'job-1',
    serviceId: 'orders',
    branch: 'main',
    targetCommit: 'abcdef1234567890',
    type: 'FULL',
    trigger: 'MANUAL',
    status: 'COMPLETED',
    attemptCount: 1,
    totalFiles: 10,
    processedFiles: 9,
    skippedFiles: 1,
    deletedFiles: 0,
    failedFiles: 0,
    excludedFiles: 0,
    contextTotalFiles: 0,
    contextReadFiles: 0,
    acceptedAt: '2026-07-21T09:00:00Z',
    startedAt: '2026-07-21T09:01:00Z',
    finishedAt: '2026-07-21T09:02:00Z',
    claimAt: '2026-07-21T09:01:00Z',
    heartbeatAt: '2026-07-21T09:01:30Z',
    availableAt: '2026-07-21T09:00:00Z',
    durationMillis: 60_000,
    cancellationRequested: false,
    failureSummary: null,
    failureDetail: null,
    ...overrides,
  }
}

export function emptyDiagram(overrides: Partial<VerifiedDiagram> = {}): VerifiedDiagram {
  return {
    type: 'COMBINED',
    mermaid: 'flowchart LR\n  orders --> billing',
    nodes: [],
    edges: [],
    links: [],
    evidence: [],
    truncated: false,
    ...overrides,
  }
}

export function deferred<T>() {
  let resolve!: (value: T | PromiseLike<T>) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise
    reject = rejectPromise
  })
  return { promise, resolve, reject }
}
