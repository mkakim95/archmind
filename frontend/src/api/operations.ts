import { requestJson } from './http'
import type { EmbeddingCoverage, IndexingJobStatus, ProjectionAvailability } from './types'

export interface ServiceOperations {
  serviceId: string
  serviceName: string
  publishedSha: string | null
  publicationGeneration: number | null
  latestAttemptStatus: IndexingJobStatus | null
  latestAttemptCommit: string | null
  oldestWaitingAt: string | null
  nextRetryAt: string | null
  lastHeartbeatAt: string | null
  projectionStatus: ProjectionAvailability
  embeddingCoverage: EmbeddingCoverage
  headStatus: 'UNKNOWN' | 'CURRENT' | 'CATCHING_UP' | 'DRIFTED'
  reasons: string[]
}

export interface OperationsPage {
  items: ServiceOperations[]
  hasMore: boolean
  asOf: string
}

export function getOperations(offset: number, limit: number) {
  return requestJson<OperationsPage>(`api/operations/services?offset=${offset}&limit=${limit}`)
}
