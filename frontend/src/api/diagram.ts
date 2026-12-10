import { requestJson } from './http'
import type { GenerateDiagramRequest, VerifiedDiagram } from './types'

export function generateDiagram(request: GenerateDiagramRequest): Promise<VerifiedDiagram | null> {
  return requestJson<VerifiedDiagram | null>('api/diagrams', {
    method: 'POST',
    body: JSON.stringify(request),
  })
}
