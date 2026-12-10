import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getService, listServices } from '@/api/catalog'
import { generateDiagram } from '@/api/diagram'
import type { VerifiedDiagram } from '@/api/types'
import ServiceTablesView from '@/views/ServiceTablesView.vue'
import { catalogService, sourceEvidence } from './fixtures'

vi.mock('vue-router', () => ({
  RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
  useRoute: () => ({ params: { id: 'orders' } }),
}))
vi.mock('@/api/catalog', () => ({
  getService: vi.fn(),
  listServices: vi.fn(),
}))
vi.mock('@/api/diagram', () => ({ generateDiagram: vi.fn() }))

function tableDiagram(): VerifiedDiagram {
  return {
    type: 'COMBINED',
    mermaid: '',
    truncated: false,
    links: [],
    evidence: [sourceEvidence()],
    nodes: [
      {
        id: 'query',
        serviceId: 'orders',
        type: 'CODE_SYMBOL',
        label: 'com.acme.ResourceRepository#find:query',
        evidenceIds: [],
      },
      {
        id: 'table',
        serviceId: 'orders',
        type: 'DATABASE_TABLE',
        label: 'app.resource',
        attributes: {
          definition: {
            source: 'JPA_ENTITY',
            entity: 'com.acme.ResourceEntity',
            evidenceId: 'evidence-1',
            columns: [
              {
                name: 'id',
                nameResolved: true,
                columnDefinition: 'UUID',
                javaType: 'UUID',
                nullable: false,
                primaryKey: true,
              },
            ],
          },
        },
        evidenceIds: ['evidence-1'],
      },
    ],
    edges: [
      {
        id: 'read',
        serviceId: 'orders',
        sourceNodeId: 'query',
        targetNodeId: 'table',
        type: 'READS_TABLE',
        evidenceIds: ['evidence-1'],
      },
    ],
  }
}

describe('ServiceTablesView', () => {
  beforeEach(() => {
    const service = catalogService()
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(generateDiagram).mockResolvedValue(tableDiagram())
  })

  it('renders the table definition before existing access details', async () => {
    const wrapper = mount(ServiceTablesView)
    await flushPromises()

    const card = wrapper.get('.fact-card')
    const structure = card.get('.table-definition')
    const uses = card.get('.fact-card__details')
    const children = [...card.element.children]

    expect(children.indexOf(structure.element)).toBeLessThan(children.indexOf(uses.element))
    expect(structure.attributes('aria-label')).toBe('Table structure for app.resource')
    expect(structure.text()).toContain('Java Entity')
    expect(structure.text()).toContain('id')
    expect(structure.text()).toContain('UUID')
    expect(structure.get('.fact-evidence').text()).toContain('Sources: 1')
    expect(uses.text()).toContain('Statements')
    expect(uses.text()).toContain('com.acme.ResourceRepository#find:query')
    expect(card.text()).toContain('Reads')
    expect(card.get('.fact-evidence').text()).toContain('Sources: 1')
  })
})
