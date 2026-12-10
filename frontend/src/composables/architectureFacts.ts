import { generateDiagram } from '@/api/diagram'
import type { CatalogService, ProjectionAvailability, VerifiedDiagram } from '@/api/types'
import { t } from '@/i18n'
import { projectionAvailabilityMessageKey } from '@/lib/projectionAvailability'

/**
 * Peers one dependency query may span. The query names every service it compares, so it has to
 * stay bounded; a catalog larger than this is reported as a limited scope rather than quietly
 * cut short.
 */
export const DEPENDENCY_SCOPE_LIMIT = 49

export interface ArchitectureFacts {
  diagram: VerifiedDiagram | null
  /**
   * What the cross-service dependency query could see. Only that query reads the architecture
   * projection, so an unavailable projection withholds dependencies and nothing else: the APIs,
   * tables, and events a service owns come from its own facts and stay complete.
   */
  projectionAvailability: ProjectionAvailability | null
  /** Why the facts below may be partial, for reasons that apply to every section of them. */
  notice: string
  error: string
  incomplete: boolean
}

/**
 * Reads the verified facts of one service: what it owns, and which services it calls. Every page
 * that shows a fact loads it here, so a fact shown in a summary and the same fact on its own page
 * can never disagree.
 */
export async function loadArchitectureFacts(
  service: CatalogService,
  catalog: CatalogService[],
): Promise<ArchitectureFacts> {
  const peers = catalog.filter((item) => item.active && item.id !== service.id)
  const scope = [service.id, ...peers.slice(0, DEPENDENCY_SCOPE_LIMIT).map((item) => item.id)]
  const scopeLimited = peers.length > DEPENDENCY_SCOPE_LIMIT
  const [local, dependencies] = await Promise.allSettled([
    generateDiagram({
      question: t('details.completeArchitectureQuestion', { name: service.name }),
      serviceIds: [service.id],
      type: 'COMBINED',
    }),
    scope.length > 1
      ? generateDiagram({
          question: t('details.httpDependenciesQuestion', { name: service.name }),
          serviceIds: scope,
          type: 'REST',
        })
      : Promise.resolve(null),
  ])
  const localFacts = local.status === 'fulfilled' ? local.value : null
  const dependencyFacts = dependencies.status === 'fulfilled' ? dependencies.value : null
  const projectionAvailability = dependencyFacts?.projectionAvailability ?? null
  const truncated = Boolean(localFacts?.truncated) || Boolean(dependencyFacts?.truncated)
  const rejected = local.status === 'rejected' || dependencies.status === 'rejected'
  return {
    diagram: mergeFacts(localFacts, dependencyFacts),
    projectionAvailability,
    notice: notice(scopeLimited, truncated),
    error: rejected ? t('details.someFactsError') : '',
    incomplete:
      scopeLimited ||
      truncated ||
      rejected ||
      projectionAvailabilityMessageKey(projectionAvailability) !== null,
  }
}

function notice(scopeLimited: boolean, truncated: boolean): string {
  if (scopeLimited) return t('details.scopeLimited')
  if (truncated) return t('details.graphCapped')
  return ''
}

function mergeFacts(
  local: VerifiedDiagram | null,
  dependencies: VerifiedDiagram | null,
): VerifiedDiagram | null {
  if (!local) return dependencies
  if (!dependencies) return local
  return {
    ...local,
    type: 'COMBINED',
    nodes: uniqueById([...local.nodes, ...dependencies.nodes]),
    edges: uniqueById([...local.edges, ...dependencies.edges]),
    links: uniqueById([...local.links, ...dependencies.links]),
    evidence: uniqueById([...local.evidence, ...dependencies.evidence]),
    truncated: local.truncated || dependencies.truncated,
    projectionAvailability:
      dependencies.projectionAvailability ?? local.projectionAvailability ?? null,
  }
}

function uniqueById<T extends { id: string }>(values: T[]): T[] {
  return [...new Map(values.map((value) => [value.id, value])).values()]
}
