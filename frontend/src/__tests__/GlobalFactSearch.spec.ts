import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, expect, it, vi } from 'vitest'
import GlobalFactSearch from '@/components/GlobalFactSearch.vue'
import { t } from '@/i18n'

vi.mock('vue-router', () => ({ useRoute: () => ({ fullPath: '/services' }), useRouter: () => ({}) }))
afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers() })

it('keeps the latest literal lookup, its role and its source together when responses arrive out of order', async () => {
  vi.useFakeTimers()
  let release!: (response: Response) => void
  const fetch = vi.fn()
    .mockImplementationOnce(() => new Promise<Response>(resolve => { release = resolve }))
    .mockResolvedValueOnce(Response.json({ hasMore: false, items: [{
      id: 'n', kind: 'DATABASE_TABLE', name: 'resource_%', serviceId: 's', serviceName: 'consumer-service',
      source: { url: 'https://forge.example/blob/abc/schema.sql#L3' }, usages: [{ role: 'READS_TABLE' }],
    }] }))
  vi.stubGlobal('fetch', fetch)
  const wrapper = mount(GlobalFactSearch, { global: { stubs: {
    RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
  } } })
  await wrapper.get('button[aria-haspopup]').trigger('click')
  const input = wrapper.get('input')
  await input.setValue('old')
  await vi.advanceTimersByTimeAsync(200)
  await input.setValue('resource_%')
  await vi.advanceTimersByTimeAsync(200)
  release(Response.json({ hasMore: false, items: [] }))
  await flushPromises()
  expect(fetch.mock.calls.map(c => c[0])).toEqual(['api/facts?q=old&offset=0', 'api/facts?q=resource_%25&offset=0'])
  expect(wrapper.get('.fact-hit').attributes('href')).toBe('/facts/n')
  expect(wrapper.get('.fact-hit').text()).toContain(t('architecture.accessRead'))
  expect(wrapper.get('a[target="_blank"]').attributes('href')).toBe('https://forge.example/blob/abc/schema.sql#L3')
})

it('restores the query and page and focuses the previous hit after the refreshed results render', async () => {
  vi.useFakeTimers()
  const entry = window.history.state
  const fetch = vi.fn().mockResolvedValue(Response.json({
    hasMore: false,
    items: ['a', 'b'].map(id => ({
      id, kind: 'DATABASE_TABLE', name: id, serviceId: 's', serviceName: 'source-service',
      source: { url: null }, usages: [],
    })),
  }))
  vi.stubGlobal('fetch', fetch)
  window.history.replaceState({ ...entry, factSearch: { username: null, query: 'resource', offset: 20, factId: 'b' } }, '')
  try {
    const wrapper = mount(GlobalFactSearch, { attachTo: document.body, global: { stubs: {
      RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
    } } })
    await wrapper.vm.$nextTick()
    expect(wrapper.get('dialog[open] input').element).toHaveProperty('value', 'resource')
    await vi.advanceTimersByTimeAsync(200)
    await flushPromises()
    expect(fetch.mock.calls[0]?.[0]).toBe('api/facts?q=resource&offset=20')
    expect(document.activeElement).toBe(wrapper.get('[data-fact-id=b]').element)
  } finally {
    window.history.replaceState(entry, '')
  }
})
