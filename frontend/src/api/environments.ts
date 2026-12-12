import { requestJson } from './http'

export interface Environment {
  environment: string
  revision: string | null
  status: 'READY' | 'INCOMPLETE' | 'PENDING'
  services: { id: string, name: string }[]
}

export interface Scope {
  environment: string
  revision: string
}

export interface Journey {
  endpoint?: string | null
  confirmed: boolean
  reason: string
  steps: {
    serviceId: string
    serviceName: string
    method: string
    path: string
    evidence: EnvironmentPage['edges'][number]['origins']
  }[]
}

export interface EnvironmentPage extends Scope {
  journeys?: Journey[]
  edges: {
    serviceId: string
    property: string
    destination: string
    origins: {
      repositoryId: string
      commitSha: string
      path: string
      startLine: number
      endLine: number
      analyzerName: string
      analyzerVersion: string
      url: string | null
    }[]
  }[]
  inputs: { repositoryId: string, branchId: string, commitSha: string, generation: number }[]
  coverage: { serviceId: string, reason: string }[]
  nextCursor: string | null
}

interface Turn {
  sessionId: string
  turnId: string
  page: EnvironmentPage
}

export const sameScope = (a: Scope, b: Scope) =>
  a.environment === b.environment && a.revision === b.revision

const base = (scope: Scope) => 'api/environments/' + encodeURIComponent(scope.environment)

export const listEnvironments = () => requestJson<Environment[]>('api/environments')

export function environmentGraph(scope: Scope, serviceId: string,
  filters: { cursor: string, q: string, destination: string }) {
  const path = serviceId ? '/services/' + encodeURIComponent(serviceId) + '/dependencies' : '/graph'
  const query = new URLSearchParams({ revision: scope.revision })
  for (const [key, value] of Object.entries(filters)) {
    if (value) query.set(key, value)
  }
  return requestJson<EnvironmentPage>(base(scope) + path + '?' + query)
}

export function askDestinations(scope: Scope, serviceId: string, sessionId?: string, question = 'DESTINATIONS') {
  return requestJson<Turn>(base(scope) + '/chat', {
    method: 'POST',
    body: JSON.stringify({ revision: scope.revision, serviceId, question, sessionId }),
  })
}

export function recoverTurn(scope: Scope, turnId: string) {
  const query = new URLSearchParams({ revision: scope.revision })
  return requestJson<Turn>(base(scope) + '/turns/' + encodeURIComponent(turnId) + '?' + query)
}
