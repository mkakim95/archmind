import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

import App from '@/App.vue'
import { environmentDiagram } from '@/lib/environmentDiagram'
import { setLocale } from '@/i18n'
import { setSession } from '@/auth/session'

const environments = ['east', 'west'].map(environment => ({
  environment, revision: environment + '1', status: 'READY', services: [{ id: 's', name: 'Source' }],
}))
const page = (environment: string) => ({
  environment, revision: environment + '1', nextCursor: 'next', inputs: [],
  edges: [{ serviceId: 's', property: 'target', destination: environment + '-destination',
    origins: [{ repositoryId: 'repo', commitSha: 'abc', analyzerName: 'source', analyzerVersion: '1',
      path: 'config.yml', startLine: 3, endLine: 4, url: 'https://example.org/source' }] }],
  coverage: [{ serviceId: 's', reason: 'MISSING_BINDING' }],
})
const fetchData = vi.fn<(url: string, init: RequestInit) => Promise<Response>>()

async function render(path: string, ...responses: (Response | Promise<Response>)[]) {
  setSession({ authenticated: true, username: 'tester', expiresAt: null })
  vi.stubGlobal('fetch', fetchData.mockReset().mockResolvedValueOnce(Response.json(environments)))
  for (const response of responses) fetchData.mockImplementationOnce(async () => response)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/services/:id/dependencies', name: 'service-dependencies', component: { template: '<div />' } },
      { path: '/:pathMatch(.*)*', component: { template: '<div>Default view</div>' } }],
  })
  await router.push(path)
  const wrapper = mount(App, { global: { plugins: [router] } })
  return { wrapper, router }
}
afterEach(() => vi.unstubAllGlobals())

it('discards an old in-flight response when switching declared configurations', async () => {
  let complete!: (response: Response) => void
  const { wrapper } = await render('/map?environment=east&revision=east1',
    new Promise(resolve => { complete = resolve }), Response.json(page('west')))
  await flushPromises()
  expect(wrapper.text()).toContain('Declared configuration')
  expect(wrapper.text()).not.toContain('Running in production')
  expect(wrapper.text()).not.toContain('Default view')
  await wrapper.get('select[name="environment"]').setValue('west')
  await flushPromises()
  complete(Response.json(page('east')))
  await flushPromises()
  expect(wrapper.text()).toContain('west-destination')
  expect(wrapper.text()).not.toContain('east-destination')
  expect(wrapper.text()).toContain('MISSING_BINDING')
  expect(wrapper.get('a[target="_blank"]').attributes('href')).toBe('https://example.org/source')
  expect(fetchData.mock.calls.map(([url]) => url)).toEqual([
    'api/environments', 'api/environments/east/graph?revision=east1',
    'api/environments/west/graph?revision=west1',
  ])
})

it('preserves scope through impact, pagination and refresh, marking previous results on conflict', async () => {
  const { wrapper, router } = await render('/services/s/dependencies?environment=east&revision=east1',
    Response.json(page('east')), Response.json(page('east')), new Response(null, { status: 409 }),
    Response.json([{ ...environments[0], revision: 'east2' }]), Response.json({ ...page('east'), revision: 'east2' }))
  await flushPromises()
  expect(fetchData.mock.calls[1]?.[0]).toBe('api/environments/east/services/s/dependencies?revision=east1')
  await wrapper.get('article a[href*="destination="]').trigger('click')
  await flushPromises()
  await wrapper.get('a[href*="cursor="]').trigger('click')
  await flushPromises()
  expect(fetchData.mock.calls[3]?.[0]).toBe('api/environments/east/graph?revision=east1&cursor=next&destination=east-destination')
  expect(wrapper.get('[role="alert"]').text()).toContain('Previous results')
  expect(wrapper.get('article').text()).toContain('east-destination')
  await wrapper.get('[role="alert"] button').trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.query).toEqual({ environment: 'east', revision: 'east2', destination: 'east-destination' })
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
})

it('recovers a scoped turn and starts a fresh conversation when switching', async () => {
  const turn = { sessionId: 'session', turnId: 't1', page: page('east') }
  const { wrapper, router } = await render('/chat?environment=east&revision=east1&turn=t1',
    Response.json(turn), Response.json({ ...turn, turnId: 't2' }),
    Response.json({ ...turn, sessionId: 'other', turnId: 't3', page: page('west') }))
  await flushPromises()
  expect(fetchData.mock.calls[1]?.[0]).toBe('api/environments/east/turns/t1?revision=east1')
  expect(wrapper.text()).toContain('east-destination')
  const ask = async () => {
    await wrapper.get('form select').setValue('s')
    await wrapper.get('form:not([role])').trigger('submit')
    await flushPromises()
  }
  await ask()
  expect(JSON.parse(String(fetchData.mock.calls[2]?.[1].body))).toEqual({
    sessionId: 'session', serviceId: 's', question: 'DESTINATIONS', revision: 'east1',
  })
  await wrapper.get('select[name="environment"]').setValue('west')
  await flushPromises()
  await ask()
  expect(JSON.parse(String(fetchData.mock.calls[3]?.[1].body))).toEqual({
    serviceId: 's', question: 'DESTINATIONS', revision: 'west1',
  })
  expect(router.currentRoute.value.query).toEqual({ environment: 'west', revision: 'west1', turn: 't3' })
  expect(fetchData).toHaveBeenCalledTimes(4)
})

it('does not fall back to unscoped facts for a partial selection or mismatched response', async () => {
  const { wrapper, router } = await render('/map?environment=east', Response.json(page('west')))
  await flushPromises()
  expect(wrapper.text()).toContain('Choose an environment and revision')
  expect(fetchData).toHaveBeenCalledTimes(1)
  await router.push('/map?environment=east&revision=east1&q=target')
  await flushPromises()
  expect(fetchData.mock.calls[1]?.[0]).toBe('api/environments/east/graph?revision=east1&q=target')
  expect(wrapper.text()).not.toContain('west-destination')
  expect(wrapper.get('[role="alert"]').text()).toContain('revision has changed')
})

it('exports only the selected graph with evidence and coverage in DOT', () => {
  const dot = environmentDiagram(page('east'), 'Declared configuration', id => id)
  expect(dot).toContain('Declared configuration · east · east1')
  expect(dot).toContain('"service:s" -> "destination:east-destination"')
  expect(dot).toContain('https://example.org/source')
  expect(dot).toContain('MISSING_BINDING')
})

it('retains repository-wide behavior and clears the old chat session upon selection', async () => {
  setLocale('ru', false)
  const { wrapper, router } = await render('/chat/old')
  await flushPromises()
  expect(wrapper.text()).toContain('Поиск по всем репозиториям')
  expect(wrapper.text()).toContain('Default view')
  await wrapper.get('select[name="environment"]').setValue('east')
  await flushPromises()
  expect(router.currentRoute.value.path).toBe('/chat')
  expect(wrapper.text()).toContain('Какие адресаты указаны в конфигурации сервиса?')
  expect(wrapper.text()).not.toContain('Default view')
  expect(fetchData).toHaveBeenCalledTimes(1)
})

it('identifies the current section and keeps its environment when navigating', async () => {
  const { wrapper } = await render('/services/s/dependencies?environment=east&revision=east1',
    Response.json(page('east')))
  await flushPromises()
  const active = wrapper.get('.app-header nav a[aria-current]')
  expect(active.text()).toBe('Services')
  expect(active.attributes('href')).toContain('/services?environment=east&revision=east1')
  expect(wrapper.find('.fact-search-trigger').exists()).toBe(false)
})

it('names the compact refresh action and keeps the current view on a failed refresh', async () => {
  const { wrapper } = await render('/chat', new Response(null, { status: 503 }), Response.json(environments))
  await flushPromises()
  const refresh = wrapper.get('.picker button')
  expect(refresh.attributes('aria-label')).toBe('Refresh environments')
  await refresh.trigger('click')
  expect(refresh.attributes('aria-busy')).toBe('true')
  await flushPromises()
  expect(wrapper.get('.picker [role=alert]').text()).toBe('Could not load environments.')
  expect(wrapper.text()).toContain('Default view')
  await refresh.trigger('click')
  await flushPromises()
  expect(wrapper.find('.picker [role=alert]').exists()).toBe(false)
  expect(refresh.attributes('aria-busy')).toBe('false')
})
