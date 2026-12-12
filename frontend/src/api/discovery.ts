import { requestJson } from './http'
import type { DiscoveryDraft, DiscoveryScan, DiscoverySubscription, ImportReceipt, ImportSummary } from './types'

const root = 'api/discovery'
export const pageSize = 50

function write(path: string, body?: unknown, method = 'POST') {
  return requestJson<{ id: string }>(root + path, {
    method,
    headers: { 'X-ArchMind-Discovery': '1' },
    body: JSON.stringify(body),
  })
}

export function subscriptions() {
  return requestJson<DiscoverySubscription[]>(root + '/subscriptions')
}

export function subscribe(draft: DiscoveryDraft) {
  return write('/subscriptions', draft)
}

export function setEnabled(id: string, enabled: boolean) {
  return write(`/subscriptions/${encodeURIComponent(id)}`, { enabled }, 'PATCH')
}

export function startScan(id: string) {
  return write(`/subscriptions/${encodeURIComponent(id)}/scans`)
}

export function preview(id: string, offset: number) {
  return requestJson<DiscoveryScan>(`${root}/scans/${encodeURIComponent(id)}?offset=${offset}&limit=${pageSize}`)
}

export function submit(id: string, selectedNames: Record<string, string>, idempotencyKey: string) {
  return write(`/scans/${encodeURIComponent(id)}/imports`, { selectedNames, idempotencyKey })
}

export function recentImports() {
  return requestJson<ImportSummary[]>(root + '/imports')
}

export function receipt(id: string) {
  return requestJson<ImportReceipt>(`${root}/imports/${encodeURIComponent(id)}`)
}

export function retry(id: string) {
  return write(`/imports/${encodeURIComponent(id)}/retry`)
}
