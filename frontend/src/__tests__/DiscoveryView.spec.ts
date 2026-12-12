import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { setSession } from '@/auth/session'
import { POLL_INTERVAL_MS } from '@/composables/useBoundedPoll'
import DiscoveryView from '@/views/DiscoveryView.vue'
import { setLocale } from '@/i18n'

const admin = { authenticated: true, username: 'admin', expiresAt: null, discoveryAdmin: true }
const source = {
  id: 'sub', provider: 'GITEA', namespace: 'team', enabled: true, intervalHours: 6,
  latestScanId: 'scan', latestState: 'COMPLETE', lastCompleteScanId: 'scan',
  targetGroupId: 'group', inheritedAccess: 3,
}
const entry = {
  fullName: 'team/source', projectId: '1', defaultBranch: 'main', decision: 'NEW', reasons: ['NEW'],
  repositoryUrl: 'https://example.org/team/source', archived: false, fork: false, empty: false,
}
const preview = {
  id: 'scan', subscriptionId: 'sub', state: 'COMPLETE', importable: true,
  createdAt: '2026-01-01T12:00:00Z', finishedAt: '2026-01-01T12:01:00Z', total: 51,
  items: [entry, { ...entry, fullName: 'team/archive', projectId: '2',
    archived: true, decision: 'ARCHIVED', reasons: ['ARCHIVED'] }],
}
const page = 'api/discovery/scans/scan?offset=0&limit=50'
const submit = 'api/discovery/scans/scan/imports'
const receipt = { id: 'import', scanId: 'scan' }
const failed = { projectId: '1', name: 'source', state: 'FAILED', errorCode: 'SOURCE_ACCESS_DENIED' }
const routes = new Map<string, unknown>()
const fetchMock = vi.fn(async (url: string, _init: RequestInit) => {
  if (!routes.has(url)) throw new Error(url)
  const result = routes.get(url)
  if (result instanceof Error) throw result
  return result instanceof Response ? result : Response.json(result)
})

beforeEach(() => {
  setSession(admin)
  vi.stubGlobal('fetch', fetchMock)
  routes.set('api/service-groups', [{ id: 'group', path: 'Platform' }])
  routes.set('api/discovery/subscriptions', [source])
  routes.set('api/discovery/imports', [])
  routes.set(page, preview)
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  fetchMock.mockClear()
  routes.clear()
  setSession(null)
})
async function render() {
  const wrapper = mount(DiscoveryView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  return wrapper
}
const checkbox = 'input[type=checkbox]'
const importButton = '[data-test="import-selected"]'

describe('DiscoveryView', () => {
  it('requires explicit choices across pages, rejects archived projects and resolves name conflicts', async () => {
    routes.set(page.replace('offset=0', 'offset=50'), { ...preview, items: [
      { ...entry, projectId: '51', fullName: 'team/consumer', decision: 'NAME_CONFLICT', reasons: ['NAME_CONFLICT'] },
    ] })
    const wrapper = await render()
    expect(wrapper.get('[data-test="import-selected"]').attributes('disabled')).toBeDefined()
    expect(wrapper.findAll('input[type=checkbox]:checked')).toHaveLength(0)
    expect(wrapper.text()).toContain('Platform')
    expect(wrapper.text()).toContain('3 principals')
    expect(wrapper.findAll(checkbox)[1]!.attributes('disabled')).toBeDefined()
    await wrapper.get(checkbox).setValue(true)
    await wrapper.get('[data-test=next]').trigger('click')
    await flushPromises()
    await wrapper.get(checkbox).setValue(true)
    expect(wrapper.get(importButton).attributes('disabled')).toBeDefined()
    const name = wrapper.get('[data-test=override]')
    await name.setValue('source')
    expect(wrapper.get(importButton).attributes('disabled')).toBeDefined()
    await name.setValue('consumer-service')
    expect(wrapper.get(importButton).attributes('disabled')).toBeUndefined()
    routes.set(submit, new Error('lost response'))
    await wrapper.get(importButton).trigger('click')
    await flushPromises()
    routes.set(submit, receipt)
    routes.set('api/discovery/imports/import', { ...receipt, items: [failed] })
    await wrapper.get(importButton).trigger('click')
    await flushPromises()
    const writes = fetchMock.mock.calls.filter(([url]) => url === submit).map(([, init]) => init)
    expect(writes).toHaveLength(2)
    expect(new Headers(writes[0]!.headers).get('X-ArchMind-Discovery')).toBe('1')
    expect(writes[1]!.body).toEqual(writes[0]!.body)
    expect(JSON.parse(String(writes[0]!.body))).toEqual({
      selectedNames: { 1: '', 51: 'consumer-service' }, idempotencyKey: expect.any(String),
    })
    expect(wrapper.text()).toContain('SOURCE_ACCESS_DENIED')
  })

  it('keeps adjacent project IDs beyond the safe integer range distinct through approval and receipt', async () => {
    const ids = ['9007199254740992', '9007199254740993']
    routes.set(page, { ...preview, items: ids.map(projectId => ({ ...entry, projectId, fullName: 'team/' + projectId })) })
    routes.set(submit, receipt)
    routes.set('api/discovery/imports/import', { ...receipt, items: ids.map(projectId => ({ ...failed, projectId })) })
    const wrapper = await render()
    const choices = wrapper.findAll(checkbox)
    await choices[0]!.setValue(true)
    expect(wrapper.findAll('input:checked')).toHaveLength(1)
    await choices[1]!.setValue(true)
    const names = wrapper.findAll('[data-test=override]')
    await names[0]!.setValue('source')
    await names[1]!.setValue('consumer')
    await wrapper.get(importButton).trigger('click')
    await flushPromises()
    const write = fetchMock.mock.calls.find(([url]) => url === submit)
    expect(JSON.parse(String(write?.[1].body)).selectedNames).toEqual({
      '9007199254740992': 'source', '9007199254740993': 'consumer',
    })
    for (const id of ids) expect(wrapper.text()).toContain('#' + id)
  })

  it.each(['FAILED', 'COMPLETE'])('blocks a non-importable %s preview', async state => {
    routes.set(page, { ...preview, state, failureCode: 'STALE', importable: false })
    const wrapper = await render()
    expect(wrapper.text()).toContain('STALE')
    expect(wrapper.get(checkbox).attributes('disabled')).toBeDefined()
    expect(wrapper.get(importButton).attributes('disabled')).toBeDefined()
  })

  it('stops polling when a scan completes', async () => {
    vi.useFakeTimers()
    routes.set(page, { ...preview, state: 'RUNNING', importable: false })
    const wrapper = await render()
    expect(wrapper.get(checkbox).attributes('disabled')).toBeDefined()
    routes.set(page, preview)
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    await flushPromises()
    expect(wrapper.get(checkbox).attributes('disabled')).toBeUndefined()
    const calls = fetchMock.mock.calls.length
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 2)
    expect(fetchMock).toHaveBeenCalledTimes(calls)
  })

  it('hides the inventory on permission loss and makes no requests without permission', async () => {
    setSession({ ...admin, discoveryAdmin: false })
    const wrapper = await render()
    expect(fetchMock).not.toHaveBeenCalled()
    expect(wrapper.find(checkbox).exists()).toBe(false)
    setSession(admin)
    const authorized = await render()
    routes.set(submit, Response.json({}, { status: 403 }))
    await authorized.get(checkbox).setValue(true)
    await authorized.get(importButton).trigger('click')
    await flushPromises()
    expect(authorized.find(checkbox).exists()).toBe(false)
  })

  it('reopens a receipt, retries failures and stops once the actual job finishes', async () => {
    vi.useFakeTimers()
    const path = 'api/discovery/imports/import'
    routes.set('api/discovery/imports', [receipt])
    routes.set(path, { ...receipt, items: [failed] })
    routes.set(path + '/retry', receipt)
    const wrapper = await render()
    await wrapper.get('[data-test=recent]').setValue(receipt.id)
    await flushPromises()
    expect(wrapper.text()).toContain(failed.errorCode)
    const queued = { ...failed, errorCode: null, state: 'QUEUED', serviceId: 'service-id',
      jobId: 'job-id', jobStatus: 'RUNNING' }
    routes.set(path, { ...receipt, items: [queued] })
    await wrapper.get('[data-test=retry]').trigger('click')
    await flushPromises()
    expect(fetchMock).toHaveBeenCalledWith(path + '/retry', expect.objectContaining({ method: 'POST' }))
    expect(wrapper.find('[data-test=retry]').exists()).toBe(false)
    expect(wrapper.text()).toContain('job-id')
    expect(wrapper.text()).toContain('Indexing')
    routes.set(path, { ...receipt, items: [{ ...queued, jobStatus: 'COMPLETED' }] })
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    await flushPromises()
    expect(wrapper.text()).toContain('Completed')
    const calls = fetchMock.mock.calls.length
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 2)
    expect(fetchMock).toHaveBeenCalledTimes(calls)
  })

  it('blocks re-submission if another scan superseded the reviewed preview', async () => {
    routes.set(submit, Response.json({}, { status: 409 }))
    const wrapper = await render()
    await wrapper.get(checkbox).setValue(true)
    await wrapper.get(importButton).trigger('click')
    await flushPromises()
    expect(wrapper.get(importButton).attributes('disabled')).toBeDefined()
    expect(wrapper.get(checkbox).attributes('disabled')).toBeDefined()
  })

  it('creates a group subscription and pauses it without leaving an editable preview', async () => {
    setLocale('ru', false)
    const path = 'api/discovery/subscriptions'
    const wrapper = await render()
    expect(wrapper.text()).toContain('Поиск репозиториев')
    await wrapper.get('form input').setValue('another-team')
    await wrapper.get('form select').setValue('group')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    const create = fetchMock.mock.calls.find(([url, init]) => url === path && init.method === 'POST')
    expect(JSON.parse(String(create?.[1].body))).toEqual({
      namespace: 'another-team', targetGroupId: 'group', intervalHours: 6, enabled: true, provider: 'GITEA',
    })
    routes.set(path + '/sub', { id: 'sub' })
    routes.set(path, [{ ...source, enabled: false }])
    await wrapper.findAll('button').find(button => button.text() === 'Приостановить')!.trigger('click')
    await flushPromises()
    expect(fetchMock).toHaveBeenCalledWith(path + '/sub', expect.objectContaining({
      method: 'PATCH', body: JSON.stringify({ enabled: false }),
    }))
    expect(wrapper.find(checkbox).exists()).toBe(false)
  })
})
