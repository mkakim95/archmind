import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, expect, it, vi } from 'vitest'
import LandscapeView from '@/views/LandscapeView.vue'
import { t } from '@/i18n'
import { catalogService, emptyDiagram, serviceGroup } from './fixtures'

afterEach(() => vi.unstubAllGlobals())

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
  await wrapper.get('select[name="focus"]').setValue('b')
  await wrapper.get('select[name="depth"]').setValue('2')
  await wrapper.get('button[value="REST"]').trigger('click')
  await flushPromises()
  expect(requests.at(-1)).toMatchObject({ focusServiceId: 'b', depth: 2, type: 'REST' })
  await wrapper.get('select[name="group"]').setValue('root')
  await flushPromises()
  expect(requests.at(-1)).toMatchObject({ serviceIds: ['a'], focusServiceId: null })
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
