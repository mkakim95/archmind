import { describe, expect, it } from 'vitest'

import type { VerifiedDiagram } from '@/api/types'
import { evidenceFor, summarizeArchitecture } from '@/lib/architecture'
import { foreignKeyDiagram } from '@/lib/tableDiagram'
import { catalogService, emptyDiagram } from './fixtures'

function diagram(): VerifiedDiagram {
  return emptyDiagram({
    nodes: [
      { id: 'orders', serviceId: 'orders', type: 'SERVICE', label: 'Orders', evidenceIds: [] },
      { id: 'billing', serviceId: 'billing', type: 'SERVICE', label: 'Billing', evidenceIds: [] },
      {
        id: 'billing-api',
        serviceId: null,
        participatingServiceIds: ['orders', 'billing'],
        type: 'API_ENDPOINT',
        label: 'GET /billing',
        evidenceIds: [],
      },
      { id: 'find', serviceId: 'orders', type: 'CODE_SYMBOL', label: 'com.acme.OrderRepository#find:query', evidenceIds: [] },
      { id: 'save', serviceId: 'orders', type: 'CODE_SYMBOL', label: 'com.acme.OrderRepository#save:update', evidenceIds: [] },
      { id: 'get-api', serviceId: 'orders', type: 'API_ENDPOINT', label: 'GET /api/orders/{id}', evidenceIds: ['e-api'] },
      { id: 'post-api', serviceId: 'orders', type: 'API_ENDPOINT', label: 'POST /api/orders', evidenceIds: [] },
      { id: 'topic', serviceId: 'orders', type: 'KAFKA_TOPIC', label: 'orders.created', evidenceIds: [] },
      { id: 'orders-table', serviceId: 'orders', type: 'DATABASE_TABLE', label: 'sales.orders', evidenceIds: [] },
      { id: 'line-table', serviceId: 'orders', type: 'DATABASE_TABLE', label: 'sales.order_line', evidenceIds: [] },
    ],
    edges: [
      { id: 'expose-get', serviceId: 'orders', sourceNodeId: 'orders', targetNodeId: 'get-api', type: 'EXPOSES_API', evidenceIds: ['e1'] },
      { id: 'expose-get-again', serviceId: 'orders', sourceNodeId: 'find', targetNodeId: 'get-api', type: 'EXPOSES_API', evidenceIds: ['e2'] },
      { id: 'expose-post', serviceId: 'orders', sourceNodeId: 'orders', targetNodeId: 'post-api', type: 'EXPOSES_API', evidenceIds: ['e1'] },
      { id: 'read', serviceId: 'orders', sourceNodeId: 'find', targetNodeId: 'orders-table', type: 'READS_TABLE', evidenceIds: ['e1'] },
      { id: 'write', serviceId: 'orders', sourceNodeId: 'save', targetNodeId: 'orders-table', type: 'WRITES_TABLE', evidenceIds: ['e2'] },
      { id: 'fk', serviceId: 'orders', sourceNodeId: 'line-table', targetNodeId: 'orders-table', type: 'REFERENCES_TABLE', evidenceIds: ['e3'] },
      { id: 'produce', serviceId: 'orders', sourceNodeId: 'save', targetNodeId: 'topic', type: 'PRODUCES_EVENT', evidenceIds: ['e1'] },
      { id: 'call', serviceId: 'orders', sourceNodeId: 'orders', targetNodeId: 'billing-api', type: 'CALLS_HTTP', evidenceIds: ['e1'] },
      { id: 'billing-exposure', serviceId: 'billing', sourceNodeId: 'billing-api', targetNodeId: 'billing', type: 'EXPOSES_API', evidenceIds: ['e1'] },
    ],
    evidence: [
      {
        id: 'e1',
        repositoryId: 'repo',
        repository: 'orders',
        filePath: 'src/main/java/com/acme/OrderRepository.java',
        startLine: 10,
        endLine: 12,
        commitSha: 'a'.repeat(40),
        analyzer: 'java-event-data',
        confidence: 1,
        url: 'https://example.test/blob/OrderRepository.java',
      },
    ],
  })
}

function diagramWithTable(attributes: Record<string, unknown>): VerifiedDiagram {
  return emptyDiagram({
    nodes: [
      {
        id: 'find',
        serviceId: 'orders',
        type: 'CODE_SYMBOL',
        label: 'com.acme.ResourceRepository#find:query',
        evidenceIds: [],
      },
      {
        id: 'resource-table',
        serviceId: 'orders',
        type: 'DATABASE_TABLE',
        label: 'app.resource',
        attributes,
        evidenceIds: [],
      },
    ],
    edges: [
      {
        id: 'read',
        serviceId: 'orders',
        sourceNodeId: 'find',
        targetNodeId: 'resource-table',
        type: 'READS_TABLE',
        evidenceIds: [],
      },
    ],
  })
}

describe('summarizeArchitecture', () => {
  it('returns independent empty sections without a diagram', () => {
    expect(summarizeArchitecture(null, 'orders')).toEqual({
      endpoints: [],
      tables: [],
      events: [],
      dependencies: [],
    })
  })

  it('lists endpoints by HTTP method and path, keeping handlers separate', () => {
    const { endpoints } = summarizeArchitecture(diagram(), 'orders', [catalogService()])

    expect(endpoints).toHaveLength(2)
    expect(endpoints.map((endpoint) => `${endpoint.method} ${endpoint.path}`)).toEqual([
      'POST /api/orders',
      'GET /api/orders/{id}',
    ])
    expect(endpoints[1]).toMatchObject({
      method: 'GET',
      path: '/api/orders/{id}',
      handlers: ['Orders', 'com.acme.OrderRepository#find:query'],
    })
    expect(endpoints[1]?.evidenceIds).toEqual(['e1', 'e-api', 'e2'])
  })

  it('falls back to the whole label when an endpoint carries no method', () => {
    const withoutMethod = emptyDiagram({
      nodes: [
        { id: 'api', serviceId: 'orders', type: 'API_ENDPOINT', label: '/api/legacy', evidenceIds: [] },
      ],
      edges: [
        { id: 'expose', serviceId: 'orders', sourceNodeId: 'api', targetNodeId: 'api', type: 'EXPOSES_API', evidenceIds: [] },
      ],
    })

    expect(summarizeArchitecture(withoutMethod, 'orders').endpoints[0]).toMatchObject({
      method: '',
      path: '/api/legacy',
    })
  })

  it('lists every table once and aggregates the access its statements prove', () => {
    const { tables } = summarizeArchitecture(diagram(), 'orders')

    expect(tables.map((table) => table.qualifiedName)).toEqual([
      'sales.order_line',
      'sales.orders',
    ])
    expect(tables[1]).toMatchObject({
      qualifiedName: 'sales.orders',
      schema: 'sales',
      name: 'orders',
      access: 'READ_WRITE',
    })
    expect(tables[1]?.queries).toEqual([
      {
        id: 'read',
        symbol: 'com.acme.OrderRepository#find:query',
        access: 'READ',
        evidenceIds: ['e1'],
      },
      {
        id: 'write',
        symbol: 'com.acme.OrderRepository#save:update',
        access: 'WRITE',
        evidenceIds: ['e2'],
      },
    ])
    expect(tables[0]).toMatchObject({ access: 'REFERENCED' })
    expect(tables[0]?.references).toEqual([
      { id: 'fk', tableId: 'orders-table', qualifiedName: 'sales.orders', evidenceIds: ['e3'] },
    ])
    expect(tables[1]?.referencedBy.map((reference) => reference.qualifiedName)).toEqual([
      'sales.order_line',
    ])
  })

  it('keeps an exact SQL table definition from typed node attributes', () => {
    const source = `CREATE TABLE app.resource (
  id UUID PRIMARY KEY,
  payload JSONB NULL
)`
    const result = summarizeArchitecture(diagramWithTable({
      definition: {
        source: 'SQL_DDL',
        columns: [
          {
            name: 'id',
            nameResolved: true,
            databaseType: 'UUID',
            nullable: false,
            primaryKey: true,
            generated: false,
          },
          {
            name: 'payload',
            nameResolved: true,
            databaseType: 'JSONB',
            nullable: true,
          },
          { name: '', databaseType: 'TEXT' },
          { databaseType: 'TEXT' },
        ],
        ddl: source,
      },
    }), 'orders').tables[0]?.definition

    expect(result).toEqual({
      source: 'SQL_DDL',
      columns: [
        {
          name: 'id',
          nameResolved: true,
          databaseType: 'UUID',
          columnDefinition: null,
          javaType: null,
          nullable: false,
          primaryKey: true,
          generated: false,
        },
        {
          name: 'payload',
          nameResolved: true,
          databaseType: 'JSONB',
          columnDefinition: null,
          javaType: null,
          nullable: true,
          primaryKey: null,
          generated: null,
        },
      ],
      ddl: source,
      ddlOmitted: false,
      entity: null,
      evidenceId: null,
    })
  })

  it('keeps JPA fields distinct from exact database types and never exposes entity DDL', () => {
    const result = summarizeArchitecture(diagramWithTable({
      definition: {
        source: 'JPA_ENTITY',
        entity: 'com.acme.ResourceEntity',
        columns: [
          {
            name: 'createdAt',
            nameResolved: false,
            columnDefinition: 'TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP',
            javaType: 'Instant',
            nullable: false,
            generated: true,
          },
        ],
        ddl: 'CREATE TABLE invented_data_should_not_be_shown',
      },
    }), 'orders').tables[0]?.definition

    expect(result).toEqual({
      source: 'JPA_ENTITY',
      columns: [
        {
          name: 'createdAt',
          nameResolved: false,
          databaseType: null,
          columnDefinition: 'TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP',
          javaType: 'Instant',
          nullable: false,
          primaryKey: null,
          generated: true,
        },
      ],
      ddl: null,
      ddlOmitted: false,
      entity: 'com.acme.ResourceEntity',
      evidenceId: null,
    })
  })

  it('supports legacy SQL column names without inventing their types', () => {
    const result = summarizeArchitecture(diagramWithTable({
      origin: 'SQL_SCHEMA',
      columns: ['id', 'status', '', 42],
      primaryKey: ['id'],
    }), 'orders').tables[0]?.definition

    expect(result).toEqual({
      source: 'SQL_DDL',
      columns: [
        expect.objectContaining({
          name: 'id',
          databaseType: null,
          columnDefinition: null,
          javaType: null,
          primaryKey: true,
        }),
        expect.objectContaining({
          name: 'status',
          databaseType: null,
          columnDefinition: null,
          javaType: null,
          primaryKey: false,
        }),
      ],
      ddl: null,
      ddlOmitted: false,
      entity: null,
      evidenceId: null,
    })
  })

  it('does not relabel unrelated legacy column attributes as SQL DDL', () => {
    const result = summarizeArchitecture(diagramWithTable({
      origin: 'FUTURE_ANALYZER',
      columns: ['id'],
    }), 'orders').tables[0]?.definition

    expect(result).toBeNull()
  })

  it('groups events by topic and names dependencies by their service', () => {
    const summary = summarizeArchitecture(diagram(), 'orders', [
      catalogService(),
      catalogService({ id: 'billing', name: 'Billing' }),
    ])

    expect(summary.events).toEqual([
      {
        id: 'PRODUCES:orders.created',
        factIds: ['produce'],
        direction: 'PRODUCES',
        topic: 'orders.created',
        participants: ['com.acme.OrderRepository#save:update'],
        evidenceIds: ['e1'],
      },
    ])
    expect(summary.dependencies).toEqual([
      expect.objectContaining({
        target: 'Billing · GET /billing',
        callers: ['Orders'],
        evidenceIds: ['e1'],
      }),
    ])
  })
})

describe('evidenceFor', () => {
  it('resolves known evidence and drops ids the diagram does not carry', () => {
    expect(evidenceFor(diagram(), ['e1', 'missing']).map((item) => item.filePath)).toEqual([
      'src/main/java/com/acme/OrderRepository.java',
    ])
    expect(evidenceFor(null, ['e1'])).toEqual([])
  })
})

describe('foreignKeyDiagram', () => {
  it('draws only the tables a foreign key connects', () => {
    const { tables } = summarizeArchitecture(diagram(), 'orders')

    const source = foreignKeyDiagram(tables)

    expect(source).toContain('flowchart LR')
    expect(source).toContain('sales.order_line')
    expect(source).toContain('sales.orders')
    expect(source).toMatch(/fk_\d+ --> fk_\d+/)
  })

  it('stays empty when no table references another', () => {
    expect(foreignKeyDiagram([])).toBe('')
  })
})
