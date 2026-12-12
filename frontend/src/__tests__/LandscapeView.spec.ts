import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, expect, it, vi } from 'vitest'
import LandscapeView from '@/views/LandscapeView.vue'
import { setLocale, t } from '@/i18n'
import { catalogService, emptyDiagram, serviceGroup, sourceEvidence } from './fixtures'

vi.mock('mermaid', () => ({
  default: {
    initialize() {},
    async parse() {},
    async render() {
      return { svg: '<svg xmlns="http://www.w3.org/2000/svg"><g class="node" id="flowchart-n_a-0"/></svg>' }
    },
  },
}))

afterEach(() => vi.unstubAllGlobals())

async function openMap() {
  const diagram = emptyDiagram({
    nodes: [{ id: 'node:a', serviceId: 'source', type: 'SERVICE', label: 'Source', evidenceIds: ['source-id'] }],
    evidence: [sourceEvidence({ id: 'source-id', filePath: 'src/Resource.java' }),
      sourceEvidence({ id: 'other-id', filePath: 'src/Other.java' })],
  })
  vi.stubGlobal('fetch', async (url: string) => {
    if (url === 'api/services') return Response.json([catalogService({ id: 'source', name: 'Source' })])
    if (url === 'api/service-groups') return Response.json([])
    return Response.json(diagram)
  })
  const wrapper = mount(LandscapeView, { attachTo: document.body })
  await flushPromises()
  return wrapper
}

it('shows only the selected evidence and returns to the same zoomed node on Escape', async () => {
  const wrapper = await openMap()
  await wrapper.get('button[aria-label="Zoom in"]').trigger('click')
  const node = wrapper.get('.mermaid-host .node')
  await node.trigger('keydown', { key: 'Enter' })
  await flushPromises()
  const panel = wrapper.get('.map-evidence')
  expect(panel.text()).toContain('src/Resource.java')
  expect(panel.text()).not.toContain('src/Other.java')
  expect(panel.get('.source-link').attributes('href')).toBe(sourceEvidence().url)
  expect(document.activeElement).toBe(panel.get('button').element)
  await panel.trigger('keydown', { key: 'Escape' })
  await flushPromises()
  expect(wrapper.find('.map-evidence').exists()).toBe(false)
  expect(document.activeElement).toBe(node.element)
  expect(wrapper.get('output').text()).toBe('125%')
})

it('lets keyboard users dismiss the export choices and return focus to the trigger', async () => {
  const wrapper = await openMap()
  const menu = wrapper.get('.map-export')
  const trigger = menu.get('summary')
  await trigger.trigger('click')
  expect(menu.element).toHaveProperty('open', true)
  expect(menu.findAll('button').map(button => button.text())).toEqual(['SVG', 'PNG', 'Mermaid'])
  await menu.get('button').trigger('keydown', { key: 'Escape' })
  expect(menu.element).toHaveProperty('open', false)
  expect(document.activeElement).toBe(trigger.element)
})

it('translates the layer labels and legend without changing the API layer values', async () => {
  setLocale('ru', false)
  const wrapper = await openMap()
  expect(wrapper.get('button[value=DATA]').text()).toBe('Данные')
  expect(wrapper.get('.map-legend').text()).toContain('Сервис')
  expect(wrapper.get('.map-legend').text()).toContain('Хранилище')
})

it('closes mobile filters on Escape without losing search or selection', async () => {
  const wrapper = await openMap()
  const toggle = wrapper.get('.map-filters__mobile-toggle')
  await toggle.trigger('click')
  await wrapper.get('input[type=search]').setValue('sou')
  await wrapper.get('input[type=search]').trigger('keydown', { key: 'Escape' })
  expect(toggle.attributes('aria-expanded')).toBe('false')
  expect(document.activeElement).toBe(toggle.element)
  await toggle.trigger('click')
  expect(wrapper.get('input[type=search]').element).toHaveProperty('value', 'sou')
  expect(wrapper.findAll('input:checked')).toHaveLength(1)
})

it('uses active services from the selected subtree and resets an excluded focus', async () => {
  const requests: Record<string, unknown>[] = []
  const fetch = vi.fn(async (url: string, init: RequestInit) => {
    if (url === 'api/services') return Response.json([
      catalogService({ id: 'a', groupId: 'child', groupPath: 'root/child' }),
      catalogService({ id: 'b', groupId: null }),
      catalogService({ id: 'c', active: false }),
    ])
    if (url === 'api/service-groups') return Response.json([
      serviceGroup({ id: 'root', path: 'root' }),
      serviceGroup({ id: 'child', path: 'root/child', parentGroupId: 'root' }),
    ])
    requests.push(JSON.parse(String(init.body)))
    return new Response(null, { status: 204 })
  })
  vi.stubGlobal('fetch', fetch)
  const wrapper = mount(LandscapeView)
  await flushPromises()
  expect(requests.at(-1)).toMatchObject({ serviceIds: ['a', 'b'], type: 'COMBINED' })
  expect(wrapper.find('select[name="depth"]').exists()).toBe(false)
  await wrapper.get('select[name="focus"]').setValue('b')
  await wrapper.get('select[name="depth"]').setValue('2')
  await wrapper.get('button[value="REST"]').trigger('click')
  await flushPromises()
  expect(requests.at(-1)).toMatchObject({ focusServiceId: 'b', depth: 2, type: 'REST' })
  await wrapper.get('select[name="group"]').setValue('root')
  await flushPromises()
  expect(requests.at(-1)).toMatchObject({ serviceIds: ['a'], focusServiceId: null, depth: 1 })
  expect(wrapper.find('select[name="depth"]').exists()).toBe(false)
  wrapper.unmount()
})

it('keeps the latest layer state when an older request finishes later', async () => {
  let finishOverview!: (response: Response) => void
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    if (url === 'api/services') return Response.json([catalogService()])
    if (url === 'api/service-groups') return Response.json([])
    if (JSON.parse(String(init.body)).type === 'COMBINED') {
      return new Promise<Response>(resolve => { finishOverview = resolve })
    }
    return Response.json(emptyDiagram({ projectionAvailability: 'PENDING' }))
  })
  const wrapper = mount(LandscapeView)
  await flushPromises()
  await wrapper.get('button[value="REST"]').trigger('click')
  await flushPromises()
  finishOverview(new Response(null, { status: 204 }))
  await flushPromises()
  expect(wrapper.text()).toContain(t('projection.pending'))
  expect(wrapper.text()).not.toContain(t('map.empty'))
  wrapper.unmount()
})

it('starts oversized groups with an explicit selection and preserves it during search', async () => {
  const services = Array.from({ length: 51 }, (_, i) => catalogService({ id: String(i), name: 'Service ' + i }))
  vi.stubGlobal('fetch', async (url: string) => Response.json(url === 'api/services' ? services : []))
  const wrapper = mount(LandscapeView)
  await flushPromises()
  expect(wrapper.findAll('input:checked')).toHaveLength(0)
  await wrapper.get('input[type=search]').setValue('Service 50')
  await wrapper.get('.scope-list input').setValue(true)
  await wrapper.get('input[type=search]').setValue('')
  expect(wrapper.findAll('.scope-list input:checked')).toHaveLength(1)
  wrapper.unmount()
})
