import type {
  CatalogService,
  DiagramEdge,
  DiagramNode,
  Evidence,
  VerifiedDiagram,
} from '@/api/types'
import type { MessageKey } from '@/i18n'

/** An inbound endpoint, one entry per HTTP method and path. */
export interface ApiEndpoint {
  id: string
  method: string
  path: string
  factIds: string[]
  handlers: string[]
  evidenceIds: string[]
}

export type TableAccess = 'READ' | 'WRITE' | 'READ_WRITE' | 'REFERENCED'

/** A statement that touches a table, kept so a table can show where its access comes from. */
export interface TableQuery {
  id: string
  symbol: string
  access: 'READ' | 'WRITE'
  evidenceIds: string[]
}

/** A foreign key between two tables. */
export interface TableReference {
  id: string
  tableId: string
  qualifiedName: string
  evidenceIds: string[]
}

export type TableDefinitionSource = 'SQL_DDL' | 'JPA_ENTITY'

/** One column exactly as far as indexed source evidence can prove it. */
export interface DatabaseColumnDefinition {
  name: string
  nameResolved: boolean | null
  databaseType: string | null
  columnDefinition: string | null
  javaType: string | null
  nullable: boolean | null
  primaryKey: boolean | null
  generated: boolean | null
}

/** A table definition extracted from SQL DDL or a mapped Java entity. */
export interface DatabaseTableDefinition {
  source: TableDefinitionSource
  columns: DatabaseColumnDefinition[]
  ddl: string | null
  ddlOmitted: boolean
  entity: string | null
  evidenceId: string | null
}

/** One distinct table, however many statements touch it. */
export interface DatabaseTable {
  id: string
  qualifiedName: string
  schema: string
  name: string
  definition: DatabaseTableDefinition | null
  access: TableAccess
  queries: TableQuery[]
  references: TableReference[]
  referencedBy: TableReference[]
  evidenceIds: string[]
}

export interface EventRelation {
  id: string
  direction: 'PRODUCES' | 'CONSUMES'
  topic: string
  factIds: string[]
  participants: string[]
  evidenceIds: string[]
}

export interface ServiceDependency {
  id: string
  target: string
  targetServiceId: string | null
  callers: string[]
  evidenceIds: string[]
}

export interface ArchitectureInventory {
  endpoints: ApiEndpoint[]
  tables: DatabaseTable[]
  events: EventRelation[]
  dependencies: ServiceDependency[]
}

/** Message keys for the access a service has to a table. */
export const TABLE_ACCESS_MESSAGE_KEYS: Record<TableAccess, MessageKey> = {
  READ: 'architecture.accessRead',
  WRITE: 'architecture.accessWrite',
  READ_WRITE: 'architecture.accessReadWrite',
  REFERENCED: 'architecture.accessReferenced',
}

const EMPTY_INVENTORY: ArchitectureInventory = {
  endpoints: [],
  tables: [],
  events: [],
  dependencies: [],
}

const METHOD_AND_PATH = /^([A-Z]+)\s+(\S.*)$/

export function summarizeArchitecture(
  diagram: VerifiedDiagram | null,
  serviceId: string,
  services: CatalogService[] = [],
): ArchitectureInventory {
  if (!diagram) return { ...EMPTY_INVENTORY }

  const nodes = new Map(diagram.nodes.map((node) => [node.id, node]))
  const owned = diagram.edges.filter((edge) => edge.serviceId === serviceId)

  return {
    endpoints: collectEndpoints(owned, nodes),
    tables: collectTables(owned, nodes),
    events: collectEvents(owned, nodes, services),
    dependencies: collectDependencies(diagram.edges, nodes, services, serviceId),
  }
}

/** Resolves the evidence a listed fact was built from. */
export function evidenceFor(
  diagram: VerifiedDiagram | null,
  evidenceIds: string[],
): Evidence[] {
  if (!diagram) return []
  const byId = new Map(diagram.evidence.map((item) => [item.id, item]))
  return evidenceIds
    .map((id) => byId.get(id))
    .filter((item): item is Evidence => Boolean(item))
}

export function totalEvidenceCount(inventory: ArchitectureInventory): number {
  const counts = [
    ...inventory.endpoints.map((item) => item.evidenceIds.length),
    ...inventory.tables.map((item) => item.evidenceIds.length),
    ...inventory.events.map((item) => item.evidenceIds.length),
    ...inventory.dependencies.map((item) => item.evidenceIds.length),
  ]
  return counts.reduce((total, count) => total + count, 0)
}

function collectEndpoints(
  edges: DiagramEdge[],
  nodes: Map<string, DiagramNode>,
): ApiEndpoint[] {
  const endpoints = new Map<string, ApiEndpoint>()
  for (const edge of edges.filter((candidate) => candidate.type === 'EXPOSES_API')) {
    const target = nodes.get(edge.targetNodeId)
    if (!target || target.type !== 'API_ENDPOINT' || target.serviceId === null) continue
    const { method, path } = splitEndpointLabel(target.label)
    const id = `${method}:${path}`
    const endpoint = endpoints.get(id) ?? {
      id,
      method,
      path,
      factIds: [],
      handlers: [],
      evidenceIds: [],
    }
    addUnique(endpoint.factIds, target.id)
    addUnique(endpoint.handlers, nodes.get(edge.sourceNodeId)?.label)
    addAll(endpoint.evidenceIds, edge.evidenceIds)
    addAll(endpoint.evidenceIds, target.evidenceIds)
    endpoints.set(id, endpoint)
  }
  return [...endpoints.values()].sort(
    (left, right) =>
      left.path.localeCompare(right.path) || left.method.localeCompare(right.method),
  )
}

/**
 * Splits the endpoint label the analyzers write, which is the HTTP method
 * followed by the path.
 */
function splitEndpointLabel(label: string): { method: string; path: string } {
  const trimmed = label.trim()
  const match = METHOD_AND_PATH.exec(trimmed)
  return match
    ? { method: match[1] ?? '', path: match[2] ?? trimmed }
    : { method: '', path: trimmed }
}

function collectTables(
  edges: DiagramEdge[],
  nodes: Map<string, DiagramNode>,
): DatabaseTable[] {
  const tables = new Map<string, DatabaseTable>()

  const table = (node: DiagramNode | undefined): DatabaseTable | null => {
    if (!node || node.type !== 'DATABASE_TABLE') return null
    const existing = tables.get(node.id)
    if (existing) return existing
    const created: DatabaseTable = {
      id: node.id,
      qualifiedName: node.label,
      ...splitTableLabel(node.label),
      definition: tableDefinition(node),
      access: 'REFERENCED',
      queries: [],
      references: [],
      referencedBy: [],
      evidenceIds: [...node.evidenceIds],
    }
    tables.set(node.id, created)
    return created
  }

  for (const edge of edges) {
    if (edge.type === 'READS_TABLE' || edge.type === 'WRITES_TABLE') {
      const target = table(nodes.get(edge.targetNodeId))
      if (!target) continue
      const access = edge.type === 'READS_TABLE' ? 'READ' : 'WRITE'
      target.access = combineAccess(target.access, access)
      target.queries.push({
        id: edge.id,
        symbol: nodes.get(edge.sourceNodeId)?.label ?? '',
        access,
        evidenceIds: [...edge.evidenceIds],
      })
      addAll(target.evidenceIds, edge.evidenceIds)
      continue
    }
    if (edge.type !== 'REFERENCES_TABLE') continue
    const source = table(nodes.get(edge.sourceNodeId))
    const target = table(nodes.get(edge.targetNodeId))
    if (!source || !target) continue
    source.references.push({
      id: edge.id,
      tableId: target.id,
      qualifiedName: target.qualifiedName,
      evidenceIds: [...edge.evidenceIds],
    })
    target.referencedBy.push({
      id: edge.id,
      tableId: source.id,
      qualifiedName: source.qualifiedName,
      evidenceIds: [...edge.evidenceIds],
    })
    addAll(source.evidenceIds, edge.evidenceIds)
  }

  for (const entry of tables.values()) {
    entry.queries.sort(
      (left, right) => left.access.localeCompare(right.access) || left.symbol.localeCompare(right.symbol),
    )
  }
  return [...tables.values()].sort((left, right) =>
    left.qualifiedName.localeCompare(right.qualifiedName),
  )
}

function tableDefinition(node: DiagramNode): DatabaseTableDefinition | null {
  const attributes = objectValue(node.attributes)
  const current = objectValue(attributes?.definition)
  if (current) {
    const source = definitionSource(current.source)
    if (source) {
      return {
        source,
        columns: arrayValue(current.columns)
          .map(columnDefinition)
          .filter((column): column is DatabaseColumnDefinition => column !== null),
        ddl: source === 'SQL_DDL' ? sourceTextValue(current.ddl) : null,
        ddlOmitted: source === 'SQL_DDL' && booleanValue(current.ddlOmitted) === true,
        entity: textValue(current.entity),
        evidenceId: textValue(current.evidenceId),
      }
    }
  }

  return legacySqlDefinition(attributes)
}

function legacySqlDefinition(
  attributes: Record<string, unknown> | null,
): DatabaseTableDefinition | null {
  if (!attributes || attributes.origin !== 'SQL_SCHEMA') return null
  const names = arrayValue(attributes.columns)
    .map(textValue)
    .filter((name): name is string => name !== null)
  if (!names.length) return null

  const hasPrimaryKeyDefinition = Array.isArray(attributes.primaryKey)
  const primaryKey = new Set(
    arrayValue(attributes.primaryKey)
      .map(textValue)
      .filter((name): name is string => name !== null),
  )
  return {
    source: 'SQL_DDL',
    columns: names.map((name) => ({
      name,
      nameResolved: true,
      databaseType: null,
      columnDefinition: null,
      javaType: null,
      nullable: null,
      primaryKey: hasPrimaryKeyDefinition ? primaryKey.has(name) : null,
      generated: null,
    })),
    ddl: null,
    ddlOmitted: false,
    entity: null,
    evidenceId: null,
  }
}

function columnDefinition(value: unknown): DatabaseColumnDefinition | null {
  if (typeof value === 'string') {
    const name = textValue(value)
    return name
      ? {
          name,
          nameResolved: true,
          databaseType: null,
          columnDefinition: null,
          javaType: null,
          nullable: null,
          primaryKey: null,
          generated: null,
        }
      : null
  }

  const column = objectValue(value)
  const name = textValue(column?.name)
  if (!column || !name) return null
  return {
    name,
    nameResolved: booleanValue(column.nameResolved),
    databaseType: textValue(column.databaseType),
    columnDefinition: textValue(column.columnDefinition),
    javaType: textValue(column.javaType),
    nullable: booleanValue(column.nullable),
    primaryKey: booleanValue(column.primaryKey),
    generated: booleanValue(column.generated),
  }
}

function definitionSource(value: unknown): TableDefinitionSource | null {
  return value === 'SQL_DDL' || value === 'JPA_ENTITY' ? value : null
}

function objectValue(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown>
    : null
}

function arrayValue(value: unknown): unknown[] {
  return Array.isArray(value) ? value : []
}

function textValue(value: unknown): string | null {
  if (typeof value !== 'string') return null
  const trimmed = value.trim()
  return trimmed ? trimmed : null
}

function sourceTextValue(value: unknown): string | null {
  return typeof value === 'string' && value.trim() ? value : null
}

function booleanValue(value: unknown): boolean | null {
  return typeof value === 'boolean' ? value : null
}

function splitTableLabel(label: string): { schema: string; name: string } {
  const separator = label.lastIndexOf('.')
  return separator < 0
    ? { schema: '', name: label }
    : { schema: label.slice(0, separator), name: label.slice(separator + 1) }
}

function combineAccess(current: TableAccess, added: 'READ' | 'WRITE'): TableAccess {
  if (current === 'REFERENCED') return added
  if (current === added) return current
  return 'READ_WRITE'
}

function collectEvents(
  edges: DiagramEdge[],
  nodes: Map<string, DiagramNode>,
  services: CatalogService[],
): EventRelation[] {
  const serviceNames = new Map(services.map((service) => [service.id, service.name]))
  const events = new Map<string, EventRelation>()
  for (const edge of edges) {
    if (edge.type !== 'PRODUCES_EVENT' && edge.type !== 'CONSUMES_EVENT') continue
    const direction = edge.type === 'PRODUCES_EVENT' ? 'PRODUCES' : 'CONSUMES'
    const topicNode = direction === 'PRODUCES'
      ? nodes.get(edge.targetNodeId)
      : nodes.get(edge.sourceNodeId)
    const symbolNode = direction === 'PRODUCES'
      ? nodes.get(edge.sourceNodeId)
      : nodes.get(edge.targetNodeId)
    if (!topicNode) continue
    const id = `${direction}:${topicNode.label}`
    const event = events.get(id) ?? {
      id,
      direction,
      topic: topicNode.label,
      factIds: [],
      participants: [],
      evidenceIds: [],
    }
    addUnique(event.factIds, edge.id)
    addUnique(event.participants, symbolNode?.label ?? serviceNames.get(edge.serviceId))
    addAll(event.evidenceIds, edge.evidenceIds)
    events.set(id, event)
  }
  return [...events.values()].sort(
    (left, right) =>
      left.topic.localeCompare(right.topic) || left.direction.localeCompare(right.direction),
  )
}

function collectDependencies(
  edges: DiagramEdge[],
  nodes: Map<string, DiagramNode>,
  services: CatalogService[],
  serviceId: string,
): ServiceDependency[] {
  const serviceNames = new Map(services.map((service) => [service.id, service.name]))
  const dependencies = new Map<string, ServiceDependency>()
  const exposures = new Map<string, DiagramEdge[]>()
  for (const edge of edges.filter((candidate) => candidate.type === 'EXPOSES_API')) {
    const resource = nodes.get(edge.sourceNodeId)
    const targetService = nodes.get(edge.targetNodeId)
    if (!resource || resource.serviceId !== null || !targetService?.serviceId) continue
    const adjacent = exposures.get(resource.id) ?? []
    adjacent.push(edge)
    exposures.set(resource.id, adjacent)
  }
  for (const edge of edges.filter(
    (candidate) => candidate.type === 'CALLS_HTTP' && candidate.serviceId === serviceId,
  )) {
    const caller = nodes.get(edge.sourceNodeId)
    const resource = nodes.get(edge.targetNodeId)
    if (!caller?.serviceId || !resource || resource.serviceId !== null) continue
    for (const exposure of exposures.get(resource.id) ?? []) {
      const targetService = nodes.get(exposure.targetNodeId)
      if (!targetService?.serviceId || targetService.serviceId === serviceId) continue
      const targetName = serviceNames.get(targetService.serviceId) ?? targetService.label
      const label = `${targetName} · ${resource.label}`
      const dependency = dependencies.get(label) ?? {
        id: label,
        target: label,
        targetServiceId: targetService.serviceId,
        callers: [],
        evidenceIds: [],
      }
      addUnique(dependency.callers, caller.label)
      addAll(dependency.evidenceIds, edge.evidenceIds)
      addAll(dependency.evidenceIds, exposure.evidenceIds)
      addAll(dependency.evidenceIds, resource.evidenceIds)
      dependencies.set(label, dependency)
    }
  }
  return [...dependencies.values()].sort((left, right) =>
    left.target.localeCompare(right.target),
  )
}

function addUnique(values: string[], candidate: string | undefined): void {
  if (candidate && !values.includes(candidate)) values.push(candidate)
}

function addAll(values: string[], candidates: string[]): void {
  for (const candidate of candidates) addUnique(values, candidate)
}
