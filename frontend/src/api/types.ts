export type SourceProvider = 'GITLAB' | 'GITHUB' | 'GITEA'

/**
 * The current sign-in, as the backend reports it. The session token itself is
 * never part of this payload: it stays in an HttpOnly cookie the browser sends
 * on its own, so nothing on the page can read or forward it.
 */
export interface SessionView {
  authenticated: boolean
  discoveryAdmin?: boolean
  username: string | null
  expiresAt: string | null
}

export type CatalogIndexingStatus =
  | 'NOT_INDEXED'
  | 'PENDING'
  | 'RUNNING'
  | 'EMBEDDING_PENDING'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELLED'

export interface ServiceGroup {
  id: string
  parentGroupId: string | null
  name: string
  slug: string
  path: string
  depth: number
  serviceCount: number
  createdAt: string
  updatedAt: string
}

export interface ServiceGroupDraft {
  name: string
  parentGroupId: string | null
}

export interface CatalogService {
  id: string
  name: string
  provider: SourceProvider
  repositoryUrl: string
  providerProjectId: number
  indexedBranch: string
  groupId: string | null
  groupPath: string | null
  language: string | null
  framework: string | null
  frameworkVersion: string | null
  buildTool: string | null
  active: boolean
  automaticIndexingAvailable: boolean
  lastIndexedCommit: string | null
  lastIndexingStatus: CatalogIndexingStatus
  architectureProjectionStatus?: ProjectionAvailability
  architectureProjectionCommit?: string | null
  createdAt: string
  updatedAt: string
}

export interface ServiceDraft {
  name: string
  provider: SourceProvider
  repositoryUrl: string
  providerProjectId: number | null
  indexedBranch: string
  groupId: string | null
  active: boolean
}

export interface EmbeddingCoverage {
  enabled: boolean
  eligible: number
  ready: number
  pending: number
  failed: number
}

export interface ServiceIndexingStatus {
  latestAttemptStatus?: IndexingJobStatus | null
  latestAttemptCommit?: string | null
  embeddingCoverage: EmbeddingCoverage
  serviceId: string
  active: boolean
  automaticIndexingAvailable: boolean
  language: string | null
  framework: string | null
  frameworkVersion: string | null
  buildTool: string | null
  lastIndexedCommit: string | null
  lastIndexingStatus: CatalogIndexingStatus
  architectureProjectionStatus?: ProjectionAvailability
  architectureProjectionCommit?: string | null
  updatedAt: string
}

export type IndexingJobType = 'INCREMENTAL' | 'FULL'

export type IndexingTrigger = 'WEBHOOK' | 'MANUAL'

export type IndexingJobStatus =
  | 'ACCEPTED'
  | 'RUNNING'
  | 'EMBEDDING_PENDING'
  | 'COMPLETED'
  | 'RETRYABLE'
  | 'FAILED'
  | 'SUPERSEDED'
  | 'CANCELLED'

export interface IndexingJob {
  id: string
  serviceId: string
  branch: string
  targetCommit: string
  type: IndexingJobType
  trigger: IndexingTrigger
  status: IndexingJobStatus
  attemptCount: number
  totalFiles: number
  processedFiles: number
  skippedFiles: number
  deletedFiles: number
  failedFiles: number
  /** Files an exclusion rule kept out of the index, counted apart from `totalFiles`. */
  excludedFiles: number
  /** Files the repository-wide context pass of a full index reads before analysis starts. */
  contextTotalFiles: number
  contextReadFiles: number
  acceptedAt: string
  startedAt: string | null
  finishedAt: string | null
  claimAt: string | null
  heartbeatAt: string | null
  availableAt: string
  durationMillis: number | null
  /** True while a stop has been asked for but the run has not reached its next file yet. */
  cancellationRequested: boolean
  failureSummary: string | null
  failureDetail: string | null
}

export interface ReindexReceipt {
  requestId: string
  accepted: boolean
}

export type IndexingCancellationOutcome =
  | 'CANCELLED'
  | 'CANCELLATION_REQUESTED'
  | 'ALREADY_FINISHED'

export interface IndexingCancellation {
  jobId: string
  /** What the request achieved. */
  outcome: IndexingCancellationOutcome
  /** What the job is now, which still reads as running while it winds down. */
  status: IndexingJobStatus
}

export interface Evidence {
  id: string
  repositoryId: string
  repository: string
  filePath: string
  startLine: number
  endLine: number
  commitSha: string
  analyzer: string
  confidence: number
  url: string
}

export type DiagramType = 'AUTO' | 'REST' | 'KAFKA' | 'DATA' | 'COMBINED'

/** Open values: capability adapters may add resource and interaction kinds. */
export type DiagramNodeType = string
export type DiagramRelationType = string

export const PROJECTION_AVAILABILITIES = [
  'READY',
  'NOT_BUILT',
  'REINDEX_REQUIRED',
  'PENDING',
  'FAILED',
] as const
export type ProjectionAvailability = (typeof PROJECTION_AVAILABILITIES)[number]

export const PATH_AVAILABILITIES = [
  ...PROJECTION_AVAILABILITIES,
  'SELECTION_TOO_NARROW',
  'NO_CONFIRMED_PATH',
] as const
export type PathAvailability = (typeof PATH_AVAILABILITIES)[number]

export interface DiagramNode {
  id: string
  serviceId: string | null
  type: DiagramNodeType
  label: string
  attributes?: Record<string, unknown> | null
  participatingServiceIds?: string[]
  evidenceIds: string[]
}

export interface DiagramEdge {
  id: string
  serviceId: string
  sourceNodeId: string
  targetNodeId: string
  type: DiagramRelationType
  evidenceIds: string[]
}

/**
 * One arrow on the drawing. Several relations between the same two nodes in the same direction
 * share a single arrow, so a link names the edges it draws rather than repeating them.
 */
export interface DiagramLink {
  id: string
  sourceNodeId: string
  targetNodeId: string
  edgeIds: string[]
  relationTypes: DiagramRelationType[]
}

export interface VerifiedDiagram {
  type: DiagramType
  mermaid: string
  nodes: DiagramNode[]
  edges: DiagramEdge[]
  links: DiagramLink[]
  evidence: Evidence[]
  truncated: boolean
  projectionAvailability?: ProjectionAvailability | null
}

export type ChatResponseMode = 'DIRECT' | 'LLM'

export type ChatAnswerStatus = 'ANSWERED' | 'INSUFFICIENT_DATA'

export interface AskChatRequest {
  sessionId?: string | null
  question: string
  serviceIds: string[]
  responseLocale: string
}

export interface CitedPassage {
  text: string
  evidenceIds: string[]
}

export interface ChatSessionSummary {
  sessionId: string
  title: string | null
  updatedAt: string
}

export interface RefusalDiagnostics {
  reason: 'NO_MATCHING_EVIDENCE' | 'LOW_CONFIDENCE' | 'PATH_UNVERIFIED' | 'PROJECTION_UNAVAILABLE' | 'ANSWER_UNVERIFIED'
  selectedServiceCount: number
  minimumConfidence: number
  indexingIssues: { serviceId: string; name: string; status: string }[]
  observations: {
    kind: 'LOW_CONFIDENCE' | 'DYNAMIC_TARGET' | 'UNSUPPORTED'
    label: string
    source: Evidence
  }[]
}

export interface ConversationMessage {
  id: string
  role: 'USER' | 'ASSISTANT' | 'SYSTEM'
  content: string
  mode?: ChatResponseMode | null
  status?: ChatAnswerStatus | null
  evidence: Evidence[]
  selectedServiceIds: string[]
  projectionAvailability?: ProjectionAvailability | null
  pathAvailability?: PathAvailability | null
  details?: {
    passages: CitedPassage[]
    diagram: VerifiedDiagram | null
    diagnostics?: RefusalDiagnostics | null
  } | null
}

export interface ChatSessionHistory extends ChatSessionSummary {
  status: 'ACTIVE' | 'ARCHIVED'
  selectedServiceIds: string[]
  messages: ConversationMessage[]
}

export interface ChatAnswer {
  diagnostics?: RefusalDiagnostics | null
  passages?: CitedPassage[]
  sessionId: string
  messageId: string
  mode: ChatResponseMode
  status: ChatAnswerStatus
  answer: string
  evidence: Evidence[]
  diagram: VerifiedDiagram | null
  projectionAvailability?: ProjectionAvailability | null
  pathAvailability?: PathAvailability | null
}

export type LlmSettingValue = string | number | boolean | null

export type LlmSettingsFieldKind =
  | 'TEXT'
  | 'PASSWORD'
  | 'URL'
  | 'NUMBER'
  | 'SELECT'
  | 'BOOLEAN'

export interface LlmSettingsFieldOption {
  value: string
  label: string
}

export interface LlmSettingsField {
  key: string
  label: string
  hint: string | null
  kind: LlmSettingsFieldKind
  required: boolean
  secret: boolean
  defaultValue: LlmSettingValue
  placeholder: string | null
  min: number | null
  max: number | null
  step: number | null
  options: LlmSettingsFieldOption[]
  constraints?: Array<
    'MUST_BE_TRUE' | 'MUST_BE_TRUE_FOR_NON_LOOPBACK_BASE_URL'
  >
}

export interface LlmProviderCapability {
  id: string
  displayName: string
  description: string
  documentationUrl: string | null
  fields: LlmSettingsField[]
}

export type LlmSettingsWriteProtection =
  | 'TOKEN_REQUIRED'
  | 'LOOPBACK_ONLY'
  | 'WRITE_DISABLED'
export type LlmSettingsStatus =
  | 'NOT_CONFIGURED'
  | 'DISABLED'
  | 'READY'
  | 'SECRET_UNAVAILABLE'

export interface LlmSettingsView {
  configured: boolean
  enabled: boolean
  providerId: string | null
  values: Record<string, LlmSettingValue>
  configuredSecretKeys: string[]
  status: LlmSettingsStatus
  version: number
  updatedAt: string | null
  secretStorageAvailable: boolean
  writeProtection: LlmSettingsWriteProtection
  providers: LlmProviderCapability[]
}

export interface UpdateLlmSettingsRequest {
  version: number
  enabled: boolean
  providerId: string
  values: Record<string, LlmSettingValue>
  secrets: Record<string, string>
  clearSecretKeys: string[]
}

export interface TestLlmSettingsResponse {
  ok: boolean
  latencyMillis: number
  message: string
}

export interface LlmModelsResponse {
  models: string[]
}

export interface GenerateDiagramRequest {
  question: string
  serviceIds: string[]
  type?: DiagramType | null
  selectedNodeIds?: string[]
  selectedEdgeIds?: string[]
}

export interface ApiErrorResponse {
  timestamp?: string
  status?: number
  code?: string
  message?: string
  detail?: string
  path?: string
  instance?: string
  fieldErrors?: Record<string, string>
}

export type DiscoveryState = 'QUEUED' | 'RUNNING' | 'RETRYABLE' | 'COMPLETE' | 'FAILED'

export interface DiscoveryDraft {
  provider: SourceProvider
  namespace: string
  targetGroupId: string | null
  intervalHours: number
  enabled: boolean
}

export interface DiscoverySubscription extends DiscoveryDraft {
  id: string
  inheritedAccess: number
  nextDueAt: string | null
  latestScanId: string | null
  latestState: DiscoveryState | null
  lastCompleteScanId: string | null
  failureCode: string | null
}

export interface DiscoveryEntry {
  projectId: string
  fullName: string
  repositoryUrl: string
  defaultBranch: string | null
  archived: boolean
  empty: boolean
  fork: boolean
  decision: 'NEW' | 'NAME_CONFLICT' | 'EXISTING' | 'INACTIVE' | 'DRIFT' | 'FORK' | 'EMPTY' | 'ARCHIVED' | 'MISSING_BRANCH'
  reasons: string[]
}

export interface DiscoveryScan {
  id: string
  subscriptionId: string
  state: DiscoveryState
  failureCode: string | null
  createdAt: string
  finishedAt: string | null
  importable: boolean
  total: number
  items: DiscoveryEntry[]
}

export interface ImportSummary {
  id: string
  scanId: string
}

export interface ImportReceipt extends ImportSummary {
  items: Array<{
    projectId: string
    name: string
    state: 'PENDING' | 'REGISTERED' | 'QUEUED' | 'FAILED'
    serviceId: string | null
    jobId: string | null
    jobStatus: string | null
    errorCode: string | null
  }>
}
