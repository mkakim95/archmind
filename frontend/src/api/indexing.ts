import { requestJson } from './http'
import type {
  IndexingCancellation,
  IndexingJob,
  ReindexReceipt,
  ServiceIndexingStatus,
} from './types'

export function getServiceStatus(serviceId: string): Promise<ServiceIndexingStatus> {
  return requestJson<ServiceIndexingStatus>(`${servicePath(serviceId)}/status`)
}

/**
 * Every unfinished indexing run, in one request.
 *
 * <p>A catalog watching an index needs one answer for all of its services. Asking each service in
 * turn made the cost of watching grow with the catalog; this response is proportional to the work
 * actually in flight.
 */
export function listActiveIndexingJobs(): Promise<IndexingJob[]> {
  return requestJson<IndexingJob[]>('api/indexing-jobs/active')
}

export function listIndexingJobs(serviceId: string, limit = 20): Promise<IndexingJob[]> {
  const query = new URLSearchParams({ limit: String(limit) })
  return requestJson<IndexingJob[]>(`${servicePath(serviceId)}/indexing-jobs?${query}`)
}

export function getIndexingJob(serviceId: string, jobId: string): Promise<IndexingJob> {
  return requestJson<IndexingJob>(
    `${servicePath(serviceId)}/indexing-jobs/${encodeURIComponent(jobId)}`,
  )
}

export function cancelIndexingJob(
  serviceId: string,
  jobId: string,
): Promise<IndexingCancellation> {
  return requestJson<IndexingCancellation>(
    `${servicePath(serviceId)}/indexing-jobs/${encodeURIComponent(jobId)}/cancel`,
    { method: 'POST' },
  )
}

export function retryEmbeddings(serviceId: string): Promise<{ requeued: number }> {
  return requestJson(`${servicePath(serviceId)}/embeddings/retry`, { method: 'POST' })
}

export function requestReindex(serviceId: string): Promise<ReindexReceipt> {
  return requestJson<ReindexReceipt>(`${servicePath(serviceId)}/reindex`, {
    method: 'POST',
  })
}

function servicePath(serviceId: string): string {
  return `api/services/${encodeURIComponent(serviceId)}`
}
