import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { POLL_INTERVAL_MS } from '@/composables/useBoundedPoll'
import { setLocale } from '@/i18n'
import OperationsView from '@/views/OperationsView.vue'
import { deferred } from './fixtures'

const service = {
  serviceId: 'source', serviceName: 'source-service',
  publishedSha: 'a'.repeat(40), publicationGeneration: 7,
  latestAttemptStatus: 'FAILED', latestAttemptCommit: 'b'.repeat(40),
  oldestWaitingAt: null, nextRetryAt: null, lastHeartbeatAt: null,
  projectionStatus: 'READY', headStatus: 'UNKNOWN',
  embeddingCoverage: { enabled: true, eligible: 4, ready: 4, pending: 0, failed: 0 },
  reasons: ['ATTEMPT_FAILED', 'HEAD_UNKNOWN'],
}
const page = { items: [service], hasMore: true, asOf: '2026-01-01T12:00:00Z' }
const initialHistory = window.history.state
const fetchPage = vi.fn<typeof fetch>()
async function render(data: unknown = page) {
  vi.stubGlobal('fetch', fetchPage.mockResolvedValueOnce(Response.json(data)))
  const wrapper = mount(OperationsView, { global: { stubs: { RouterLink: RouterLinkStub } } })
  await flushPromises()
  return wrapper
}

afterEach(() => {
  window.history.replaceState(initialHistory, '')
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  fetchPage.mockReset()
  setLocale('en', false)
})

describe('OperationsView', () => {
  const current = { ...service, headStatus: 'CURRENT', latestAttemptStatus: 'COMPLETED', reasons: [] }

  it('filters this page by issues without hiding navigation or flagging routine progress', async () => {
    const items = [
      current, { ...current, headStatus: 'CATCHING_UP', projectionStatus: 'PENDING', reasons: ['VECTOR_PENDING'] },
      { ...current, reasons: ['VECTOR_FAILED'], embeddingCoverage: { ...current.embeddingCoverage, enabled: false } },
      { ...current, headStatus: 'UNKNOWN' }, { ...current, headStatus: 'DRIFTED' },
      { ...current, projectionStatus: 'FAILED' }, { ...current, projectionStatus: 'REINDEX_REQUIRED' },
      ...['LEASE_EXPIRED', 'BLOCKED_PREDECESSOR', 'ATTEMPT_FAILED', 'VECTOR_FAILED'].map(reason =>
        ({ ...current, reasons: [reason] })),
    ].map((row, i) => ({ ...row, serviceId: String(i), serviceName: 'service-' + i }))
    const wrapper = await render({ ...page, items })
    const filter = wrapper.get('[data-test=attention]')
    expect(filter.text()).toContain('8')
    await filter.trigger('click')
    expect(wrapper.findAll('article h2').map(el => el.text())).toEqual(items.slice(3).map(item => item.serviceName))
    expect(fetchPage).toHaveBeenCalledTimes(1)
    fetchPage.mockResolvedValueOnce(Response.json({ ...page, items: [current], hasMore: false }))
    await wrapper.get('[data-test=next]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('No services need attention on this page')
    expect(wrapper.get('[data-test=previous]').attributes('disabled')).toBeUndefined()
    await wrapper.get('[data-test=all]').trigger('click')
    expect(wrapper.findAll('article')).toHaveLength(1)
  })

  it('omits single-page navigation and updates the active filter after a refresh', async () => {
    const wrapper = await render({ ...page, hasMore: false })
    expect(wrapper.find('[data-test=next]').exists()).toBe(false)
    await wrapper.get('[data-test=attention]').trigger('click')
    expect(wrapper.get('article').text()).toContain('Review the failure')
    fetchPage.mockResolvedValueOnce(Response.json({ ...page, items: [current], hasMore: false }))
    await wrapper.get('[data-test=refresh]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test=attention]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.find('article').exists()).toBe(false)
  })

  it.each([['en', 'Failed', 'provider'], ['ru', 'Ошибка', 'провайдер']] as const)(
    'separates publication from failed attempt and provider issues in %s',
    async (locale, failure, provider) => {
      setLocale(locale, false)
      const wrapper = await render()
      expect(wrapper.get('[data-test=published]').text()).toContain('aaaaaaaa')
      expect(wrapper.get('[data-test=published]').text()).toContain('7')
      expect(wrapper.get('[data-test=attempt]').text()).toContain('bbbbbbbb')
      expect(wrapper.get('[data-test=attempt]').text()).toContain(failure)
      expect(wrapper.get('time').attributes('datetime')).toBe(page.asOf)
      expect(wrapper.text()).toContain(provider)
      expect(wrapper.getComponent(RouterLinkStub).props('to')).toBe('/services/source')
      wrapper.unmount()
    },
  )

  it('restores the last successful page when returning from service details', async () => {
    const wrapper = await render()
    fetchPage.mockResolvedValueOnce(Response.json({ ...page, hasMore: false }))
    await wrapper.get('[data-test=next]').trigger('click')
    await flushPromises()
    wrapper.unmount()
    const restored = await render()
    expect(fetchPage.mock.calls.at(-1)?.[0]).toBe('api/operations/services?offset=50&limit=50')
    restored.unmount()
  })

  it('reports missing publication, expired lease and missing vectors independently', async () => {
    const wrapper = await render({ ...page, items: [{
      ...service, publishedSha: null, publicationGeneration: null, latestAttemptStatus: 'RUNNING',
      projectionStatus: 'NOT_BUILT', headStatus: 'CATCHING_UP',
      embeddingCoverage: { enabled: true, eligible: 0, ready: 0, pending: 0, failed: 0 },
      reasons: ['NEVER_INDEXED', 'PROJECTION_INCOMPLETE', 'LEASE_EXPIRED', 'CATCHING_UP'],
    }, {
      ...service, serviceId: 'consumer', serviceName: 'consumer-service',
      embeddingCoverage: { ...service.embeddingCoverage, ready: 3 },
      reasons: [...service.reasons, 'VECTOR_PENDING'],
    }] })
    expect(wrapper.get('[data-test=published]').text()).toContain('Not indexed')
    expect(wrapper.text()).toContain('automatic reclaim')
    expect(wrapper.text()).toContain('incomplete')
    expect(wrapper.text()).not.toContain('Retry failed embeddings')
    wrapper.unmount()
  })

  it('recommends only embedding retry for failed vectors and suppresses it while disabled', async () => {
    const row = {
      ...service, latestAttemptStatus: 'COMPLETED', latestAttemptCommit: service.publishedSha,
      headStatus: 'CURRENT', reasons: ['VECTOR_FAILED'],
      embeddingCoverage: { ...service.embeddingCoverage, ready: 3, failed: 1 },
    }
    const wrapper = await render({ ...page, items: [row] })
    expect(wrapper.text()).toContain('Retry failed embeddings')
    expect(wrapper.text()).not.toMatch(/reindex/i)
    fetchPage.mockResolvedValueOnce(Response.json({ ...page, items: [{
      ...row, embeddingCoverage: { ...row.embeddingCoverage, enabled: false },
      reasons: ['EMBEDDINGS_DISABLED', 'VECTOR_FAILED'],
    }] }))
    await wrapper.get('[data-test=refresh]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('disabled')
    expect(wrapper.text()).not.toContain('Retry failed embeddings')
    wrapper.unmount()
  })

  it('preserves a stale page on failure and lets the operator navigate back from an empty page', async () => {
    const wrapper = await render()
    fetchPage.mockRejectedValueOnce(new Error('private detail'))
    await wrapper.get('[data-test=next]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role=alert]').text()).toContain('stale')
    expect(wrapper.text()).not.toContain('private detail')
    expect(wrapper.text()).toContain(service.serviceName)
    fetchPage.mockResolvedValueOnce(Response.json({ ...page, items: [], hasMore: false }))
    await wrapper.get('[data-test=next]').trigger('click')
    await flushPromises()
    expect(fetchPage.mock.calls[2]?.[0]).toBe('api/operations/services?offset=50&limit=50')
    expect(wrapper.text()).toContain('No active services')
    expect(wrapper.find('[role=alert]').exists()).toBe(false)
    fetchPage.mockResolvedValueOnce(Response.json(page))
    await wrapper.get('[data-test=previous]').trigger('click')
    await flushPromises()
    expect(fetchPage.mock.calls[3]?.[0]).toBe('api/operations/services?offset=0&limit=50')
    expect(wrapper.text()).toContain(service.serviceName)
    wrapper.unmount()
  })

  it('ignores a delayed poll across tab suspension and stops polling on unmount', async () => {
    vi.useFakeTimers()
    const visibility = vi.spyOn(document, 'visibilityState', 'get')
    const wrapper = await render()
    const older = deferred<Response>()
    fetchPage.mockReturnValueOnce(older.promise)
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    visibility.mockReturnValue('hidden')
    document.dispatchEvent(new Event('visibilitychange'))
    await vi.advanceTimersByTimeAsync(60_000)
    expect(fetchPage).toHaveBeenCalledTimes(2)
    fetchPage.mockResolvedValueOnce(Response.json({ ...page, items: [], hasMore: false }))
    visibility.mockReturnValue('visible')
    document.dispatchEvent(new Event('visibilitychange'))
    await flushPromises()
    older.resolve(Response.json(page))
    await flushPromises()
    expect(wrapper.text()).toContain('No active services')
    wrapper.unmount()
    await vi.advanceTimersByTimeAsync(60_000)
    expect(fetchPage).toHaveBeenCalledTimes(3)
  })
})
