import { requestJson } from './http'

export interface ScopeNeighbor {
  serviceId: string
  selectedServiceId: string
  resourceName: string
  selectedInteractionId: string
  neighborInteractionId: string
}

export function listScopeNeighbors(serviceIds: string[], signal: AbortSignal): Promise<ScopeNeighbor[]> {
  return requestJson('api/chat/scope/neighbors', {
    method: 'POST', signal, body: JSON.stringify({ serviceIds }),
  })
}
