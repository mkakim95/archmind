import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getService, listServices } from '@/api/catalog'
import { generateDiagram } from '@/api/diagram'
import type { GenerateDiagramRequest, VerifiedDiagram } from '@/api/types'
import ServiceApisView from '@/views/ServiceApisView.vue'
import ServiceDependenciesView from '@/views/ServiceDependenciesView.vue'
import { catalogService, emptyDiagram, sourceEvidence } from './fixtures'

vi.mock('vue-router', () => ({
  RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
  useRoute: () => ({ params: { id: 'orders' } }),
}))
vi.mock('@/api/catalog', () => ({
  getService: vi.fn(),
  listServices: vi.fn(),
}))
vi.mock('@/api/diagram', () => ({ generateDiagram: vi.fn() }))

const PROJECTION_NOT_BUILT = 'The architecture projection has not been built yet.'

/** The facts a service owns: its own APIs, read without the cross-service projection. */
function ownedFacts(): VerifiedDiagram {
  return emptyDiagram({
    evidence: [sourceEvidence()],
    nodes: [
      {
        id: 'handler',
        serviceId: 'orders',
        type: 'CODE_SYMBOL',
        label: 'com.acme.ResourceController#list',
        evidenceIds: ['evidence-1'],
      },
      {
        id: 'endpoint',
        serviceId: 'orders',
        type: 'API_ENDPOINT',
        label: 'GET /api/resources',
        evidenceIds: ['evidence-1'],
      },
    ],
    edges: [
      {
        id: 'exposes',
        serviceId: 'orders',
        sourceNodeId: 'handler',
        targetNodeId: 'endpoint',
        type: 'EXPOSES_API',
        evidenceIds: ['evidence-1'],
      },
    ],
  })
}

/** What the dependency query returns while the projection it reads has not been built. */
function unavailableDependencies(): VerifiedDiagram {
  return emptyDiagram({ type: 'REST', mermaid: '', projectionAvailability: 'NOT_BUILT' })
}

describe('service fact pages', () => {
  beforeEach(() => {
    const service = catalogService()
    const peer = catalogService({ id: 'billing', name: 'Billing' })
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service, peer])
    vi.mocked(generateDiagram).mockImplementation((request: GenerateDiagramRequest) =>
      Promise.resolve(request.type === 'REST' ? unavailableDependencies() : ownedFacts()),
    )
  })

  it('reports an unavailable projection on the page whose facts it withholds', async () => {
    const wrapper = mount(ServiceDependenciesView)
    await flushPromises()

    expect(wrapper.text()).toContain(PROJECTION_NOT_BUILT)
    expect(wrapper.text()).not.toContain('Nothing found.')
  })

  it('stays quiet about the projection on pages built from facts the service owns', async () => {
    const wrapper = mount(ServiceApisView)
    await flushPromises()

    expect(wrapper.text()).toContain('GET')
    expect(wrapper.text()).toContain('/api/resources')
    expect(wrapper.text()).not.toContain('architecture projection')
  })

  it('reads dependencies against the catalog, so peers are named as the catalog names them', async () => {
    vi.mocked(generateDiagram).mockImplementation((request: GenerateDiagramRequest) =>
      Promise.resolve(
        request.type === 'REST'
          ? emptyDiagram({
              type: 'REST',
              evidence: [sourceEvidence()],
              nodes: [
                {
                  id: 'client',
                  serviceId: 'orders',
                  type: 'CODE_SYMBOL',
                  label: 'com.acme.BillingClient#charge',
                  evidenceIds: ['evidence-1'],
                },
                {
                  id: 'resource',
                  serviceId: null,
                  type: 'API_ENDPOINT',
                  label: 'POST /api/charges',
                  evidenceIds: ['evidence-1'],
                },
                {
                  id: 'peer',
                  serviceId: 'billing',
                  type: 'SERVICE',
                  label: 'billing-service',
                  evidenceIds: [],
                },
              ],
              edges: [
                {
                  id: 'calls',
                  serviceId: 'orders',
                  sourceNodeId: 'client',
                  targetNodeId: 'resource',
                  type: 'CALLS_HTTP',
                  evidenceIds: ['evidence-1'],
                },
                {
                  id: 'exposed-by',
                  serviceId: 'billing',
                  sourceNodeId: 'resource',
                  targetNodeId: 'peer',
                  type: 'EXPOSES_API',
                  evidenceIds: ['evidence-1'],
                },
              ],
              projectionAvailability: 'READY',
            })
          : ownedFacts(),
      ),
    )

    const wrapper = mount(ServiceDependenciesView)
    await flushPromises()

    expect(wrapper.text()).toContain('Billing · POST /api/charges')
    expect(wrapper.text()).not.toContain('billing-service')
    expect(wrapper.text()).not.toContain(PROJECTION_NOT_BUILT)
  })
})
