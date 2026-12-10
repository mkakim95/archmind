import { requestJson } from './http'
import type { GenerateDiagramRequest, VerifiedDiagram } from './types'

export function generateDiagram(request: GenerateDiagramRequest): Promise<VerifiedDiagram | null> {
  return requestJson<VerifiedDiagram | null>('api/diagrams', {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export interface LandscapeRequest {
  serviceIds: string[]
  type: Exclude<VerifiedDiagram['type'], 'AUTO'>
  focusServiceId: string | null
  depth: number
}

export function loadLandscape(request: LandscapeRequest, signal: AbortSignal): Promise<VerifiedDiagram | null> {
  return requestJson('api/diagrams/landscape', {
    method: 'POST',
    body: JSON.stringify(request),
    signal,
  })
}
