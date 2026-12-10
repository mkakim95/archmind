import { requestJson } from './http'

export interface FactSource {
  commitSha: string
  filePath: string | null
  startLine: number | null
  endLine: number | null
  url: string | null
}

export interface IndexedFact {
  id: string
  kind: string
  name: string
  serviceId: string
  serviceName: string
  repositoryId: string
  source: FactSource
  usages: { role: string; symbol: string; source: FactSource }[]
}

export function searchFacts(q: string, offset: number, signal: AbortSignal) {
  const params = new URLSearchParams({ q, offset: String(offset) })
  return requestJson<{ items: IndexedFact[]; hasMore: boolean }>(`api/facts?${params}`, { signal })
}

export function getFact(id: string, signal: AbortSignal) {
  return requestJson<IndexedFact>(`api/facts/${encodeURIComponent(id)}`, { signal })
}
