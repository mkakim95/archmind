import { requestJson } from './http'
import type { FactSource } from './facts'

export interface ImpactResource {
  id: string
  kind: string
  namespaceKey: string
  displayName: string
}

export interface ImpactEvidence extends FactSource {
  repositoryId: string
  repositoryName: string
}

export type ImpactStatus = 'CONFIRMED' | 'CANDIDATE'

export interface ImpactService {
  serviceId: string
  serviceName: string
  roles: string[]
  direct: boolean
  status: ImpactStatus
}

export interface ImpactResult {
  resource: ImpactResource
  revision: string
  complete: boolean
  coverage: {
    ready: number
    total: number
    skipped: { serviceId: string; serviceName: string; reason: string }[]
  }
  services: ImpactService[]
  matches: { serviceId: string; serviceName: string; evidence: ImpactEvidence[] }[]
  nextCursor: string | null
}

export interface ImpactPath {
  status: ImpactStatus
  steps: {
    serviceId: string
    serviceName: string
    resourceId: string
    resourceName: string
    interactionType: string
    gapBefore: boolean
    evidence: ImpactEvidence[]
  }[]
}

export function resolveImpact(serviceId: string, factIds: string[], signal: AbortSignal) {
  const params = new URLSearchParams({ serviceId })
  for (const id of factIds) params.append('factId', id)
  return requestJson<{ resources: ImpactResource[]; reason?: string | null }>(
    `api/impact/resolve?${params}`, { signal },
  )
}

export function getImpact(id: string, cursor: string | null, signal: AbortSignal) {
  const query = cursor ? '?' + new URLSearchParams({ cursor }) : ''
  return requestJson<ImpactResult>(`api/impact/resources/${encodeURIComponent(id)}${query}`, { signal })
}

export function getImpactPaths(id: string, serviceId: string, revision: string, cursor: string | null, signal: AbortSignal) {
  const params = new URLSearchParams({ revision })
  if (cursor) params.set('cursor', cursor)
  return requestJson<{ paths: ImpactPath[]; nextCursor: string | null; truncated: boolean }>(
    `api/impact/resources/${encodeURIComponent(id)}/services/${encodeURIComponent(serviceId)}/paths?${params}`,
    { signal },
  )
}
