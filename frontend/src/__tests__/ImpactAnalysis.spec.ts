import { flushPromises, mount } from '@vue/test-utils'
import { RouterView, createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { getService, listServices } from '@/api/catalog'
import { generateDiagram } from '@/api/diagram'
import routes from '@/router'
import { catalogService, deferred, emptyDiagram } from './fixtures'

vi.mock('@/api/catalog', () => ({ getService: vi.fn(), listServices: vi.fn() }))
vi.mock('@/api/diagram', () => ({ generateDiagram: vi.fn() }))
afterEach(() => vi.unstubAllGlobals())

const resource = { id: 'r1', displayName: 'resource.changed', kind: 'EVENT_CHANNEL', namespaceKey: 'cluster-one' }
const source = {
  repositoryId: 'repo', repositoryName: 'consumer-repo', commitSha: 'a'.repeat(40),
  filePath: 'src/handler.kt', startLine: 12, endLine: 15,
  url: 'https://forge.example/repo/blob/' + 'a'.repeat(40) + '/src/handler.kt#L12-L15',
}
const row = {
  serviceId: 'consumer', serviceName: 'consumer-service', roles: ['CONSUMES_EVENT'],
  direct: true, status: 'CONFIRMED',
}
const first = {
  resource, revision: 'rev1', complete: true, coverage: { ready: 3, total: 4, skipped: [
    { serviceId: 'skipped', serviceName: 'pending-service', reason: 'PENDING' },
  ] }, services: [row], matches: [{ serviceId: 'unknown', serviceName: 'unknown-service', evidence: [source] }],
  nextCursor: null,
}
const step = { serviceId: 'consumer', serviceName: 'consumer-service', resourceId: 'r1',
  resourceName: 'resource.changed', interactionType: 'CONSUMES_EVENT', gapBefore: false, evidence: [source] }
const json = (body: unknown) => Response.json(body)

async function openPage(path: string) {
  const router = createRouter({ history: createMemoryHistory(), routes: routes.options.routes })
  await router.push(path)
  await router.isReady()
  const wrapper = mount(RouterView, { global: { plugins: [router] } })
  await flushPromises()
  return { router, wrapper }
}

describe('resource impact', () => {
  beforeEach(() => {
    const service = catalogService({ id: 'owner', name: 'source-service' })
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(generateDiagram).mockResolvedValue(emptyDiagram({
      nodes: [
        { id: 'node:handler', serviceId: 'owner', type: 'CODE_SYMBOL', label: 'handler', evidenceIds: [] },
        { id: 'node:endpoint', serviceId: 'owner', type: 'API_ENDPOINT', label: 'GET /resource', evidenceIds: [] },
        { id: 'node:topic', serviceId: 'owner', type: 'KAFKA_TOPIC', label: 'resource.changed', evidenceIds: [] },
        { id: 'node:table', serviceId: 'owner', type: 'DATABASE_TABLE', label: 'items', evidenceIds: [] },
      ],
      edges: [
        { id: 'relation:expose', serviceId: 'owner', type: 'EXPOSES_API', sourceNodeId: 'node:handler', targetNodeId: 'node:endpoint', evidenceIds: [] },
        { id: 'relation:read', serviceId: 'owner', type: 'READS_TABLE', sourceNodeId: 'node:handler', targetNodeId: 'node:table', evidenceIds: [] },
        { id: 'relation:consume1', serviceId: 'owner', type: 'CONSUMES_EVENT', sourceNodeId: 'node:topic', targetNodeId: 'node:handler', evidenceIds: [] },
        { id: 'relation:consume2', serviceId: 'owner', type: 'CONSUMES_EVENT', sourceNodeId: 'node:topic', targetNodeId: 'node:handler', evidenceIds: [] },
      ],
    }))
  })

  it.each([
    ['apis', ['endpoint'], 'API_ENDPOINT', 'GET /resource', ['CALLS_HTTP'], 'Calls API'],
    ['tables', ['table'], 'DATA_RESOURCE', 'items', ['READS_TABLE', 'WRITES_TABLE'], 'Reads and writes'],
    ['events', ['consume1', 'consume2'], 'EVENT_CHANNEL', 'resource.changed', ['CONSUMES_EVENT'], 'Consumes'],
  ] as const)('opens the selected resource from the %s card by stored fact identity', async (section, factIds, kind, name, roles, roleLabel) => {
    const selected = { ...resource, kind, displayName: name }
    const fetch = vi.fn().mockResolvedValueOnce(json({ resources: [selected] }))
      .mockResolvedValueOnce(json({ ...first, resource: selected, services: [{ ...row, roles }], matches: [] }))
    vi.stubGlobal('fetch', fetch)
    const { wrapper, router } = await openPage('/services/owner/' + section)
    const link = wrapper.get('.fact-card a.impact-action')
    await link.trigger('click')
    await flushPromises()
    await vi.waitFor(() => expect(wrapper.text()).toContain('consumer-service'))
    const request = new URL(fetch.mock.calls[0]?.[0], 'https://test.example/')
    expect(wrapper.get('.impact-resource').text()).toContain(name)
    expect(wrapper.get('.impact-role').text()).toContain(roleLabel)
    expect(request.pathname).toBe('/api/impact/resolve')
    expect(request.searchParams.get('serviceId')).toBe('owner')
    expect(request.searchParams.getAll('factId')).toEqual(factIds)
    expect(router.currentRoute.value.path).toBe('/impact/resources/r1')
  })

  it('waits for a namespace choice and shows the reason for an unresolvable card', async () => {
    const fetch = vi.fn().mockResolvedValueOnce(json({ resources: [resource, { ...resource, id: 'r2', namespaceKey: 'cluster-two' }] }))
      .mockResolvedValueOnce(json({ resources: [], reason: 'PENDING' }))
    vi.stubGlobal('fetch', fetch)
    const { wrapper, router } = await openPage('/services/owner/impact?factId=one')
    expect(wrapper.get('a[href="/impact/resources/r2"]').text()).toContain('cluster-two')
    expect(fetch).toHaveBeenCalledTimes(1)
    await router.push('/services/owner/impact?factId=two')
    await flushPromises()
    expect(wrapper.text()).toMatch(/updating/i)
    expect(wrapper.text()).not.toContain('cluster-two')
  })

  it('loads multiple paths only after expansion, identifies the gap, and preserves source ranges', async () => {
    const relay = { ...step, serviceId: 'relay', serviceName: 'relay-service' }
    const call = { ...relay, resourceId: 'api', resourceName: 'GET /items', interactionType: 'CALLS_HTTP', gapBefore: true }
    const handler = { ...call, serviceId: 'consumer', serviceName: 'consumer-service', interactionType: 'EXPOSES_API', gapBefore: false }
    const fetch = vi.fn().mockResolvedValueOnce(json(first))
      .mockResolvedValueOnce(json({ paths: [{ status: 'CONFIRMED', steps: [step] }], nextCursor: 'p2', truncated: false }))
      .mockResolvedValueOnce(json({ paths: [{ status: 'CANDIDATE', steps: [relay, call, handler] }], nextCursor: 'p3', truncated: true }))
    vi.stubGlobal('fetch', fetch)
    const { wrapper } = await openPage('/impact/resources/r1')
    expect(fetch).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('3 of 4')
    expect(wrapper.text()).toContain('pending-service')
    expect(wrapper.get('.impact-matches').text()).toContain('unknown-service')
    const toggle = wrapper.get('button[aria-expanded]')
    await toggle.trigger('click')
    await flushPromises()
    expect(String(fetch.mock.calls[1]?.[0])).toContain('r1/services/consumer/paths?revision=rev1')
    expect(wrapper.get('.impact-paths a').attributes('href')).toBe(source.url)
    expect(wrapper.get('.impact-paths').text()).toContain('consumer-repo')
    expect(wrapper.get('.impact-paths').text()).toContain('12–15')
    await wrapper.get('.impact-paths button').trigger('click')
    await flushPromises()
    expect(String(fetch.mock.calls[2]?.[0])).toContain('cursor=p2')
    expect(wrapper.findAll('.impact-path')).toHaveLength(2)
    expect(wrapper.get('.impact-gap').text()).toContain('resource.changed')
    expect(wrapper.get('.impact-gap').text()).toContain('GET /items')
    expect(wrapper.get('.impact-paths').text()).toMatch(/incomplete/i)
  })

  it('shows partial and zero coverage, and discards a late response for a previous selection', async () => {
    const late = deferred<Response>()
    const fetch = vi.fn().mockImplementationOnce(() => late.promise)
      .mockResolvedValueOnce(json({ ...first, resource: { ...resource, id: 'r2' }, coverage: { ...first.coverage, ready: 1, total: 2 }, services: [], matches: [] }))
      .mockResolvedValueOnce(json({ ...first, resource: { ...resource, id: 'r3' }, coverage: { ...first.coverage, ready: 0 },
        services: [], matches: [] }))
    vi.stubGlobal('fetch', fetch)
    const { wrapper, router } = await openPage('/impact/resources/r1')
    await router.push('/impact/resources/r2')
    await flushPromises()
    late.resolve(json(first))
    await flushPromises()
    expect(wrapper.text()).not.toContain('consumer-service')
    expect(wrapper.text()).toMatch(/no dependent services.*one service checked/i)
    await router.push('/impact/resources/r3')
    await flushPromises()
    expect(wrapper.text()).toMatch(/cannot be checked/i)
    expect(wrapper.text()).not.toMatch(/no dependent services/i)
  })

  it('distinguishes interrupted traversal from missing index coverage when no rows have been found', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(json({
      ...first, complete: false, services: [], matches: [], coverage: { total: 3, ready: 3, skipped: [] },
    })))
    const { wrapper } = await openPage('/impact/resources/r1')
    expect(wrapper.text()).toContain('Checked 3 of 3 services')
    expect(wrapper.text()).toMatch(/traversal.*incomplete/i)
    expect(wrapper.text()).not.toMatch(/no dependent services found/i)
    expect(wrapper.text()).not.toMatch(/cannot be checked/i)
  })

  it('prompts for a fresh result after a cursor conflict and clears paths from the previous revision', async () => {
    const fetch = vi.fn().mockResolvedValueOnce(json({ ...first, nextCursor: 'next' }))
      .mockResolvedValueOnce(json({ paths: [{ status: 'CONFIRMED', steps: [step] }], nextCursor: null, truncated: false }))
      .mockResolvedValueOnce(json({ ...first, services: [{ ...row, serviceId: 'next', serviceName: 'next-service' }], nextCursor: 'last' }))
      .mockResolvedValueOnce(Response.json({}, { status: 409 }))
      .mockResolvedValueOnce(json({ ...first, revision: 'rev2', services: [], matches: [] }))
    vi.stubGlobal('fetch', fetch)
    const { wrapper } = await openPage('/impact/resources/r1')
    await wrapper.get('button[aria-expanded]').trigger('click')
    await flushPromises()
    await wrapper.get('button.impact-more').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.impact-row')).toHaveLength(2)
    expect(wrapper.findAll('.impact-matches li.fact-card')).toHaveLength(1)
    expect(wrapper.find('.impact-paths').exists()).toBe(true)
    await wrapper.get('button.impact-more').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toMatch(/index.*changed/i)
    await wrapper.get('[role="alert"] button').trigger('click')
    await flushPromises()
    expect(wrapper.find('.impact-paths').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('consumer-service')
  })
})
