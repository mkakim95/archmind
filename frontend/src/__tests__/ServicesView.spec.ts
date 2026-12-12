import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { changeServiceActivation, createService, listServices, updateService } from '@/api/catalog'
import {
  createServiceGroup,
  deleteServiceGroup,
  listServiceGroups,
  updateServiceGroup,
} from '@/api/groups'
import { ApiClientError } from '@/api/http'
import { listActiveIndexingJobs, listIndexingJobs, requestReindex } from '@/api/indexing'
import type { CatalogService, IndexingJob } from '@/api/types'
import { POLL_INTERVAL_MS } from '@/composables/useBoundedPoll'
import ServicesView from '@/views/ServicesView.vue'
import { catalogService, deferred, indexingJob, serviceGroup } from './fixtures'

vi.mock('@/api/catalog', () => ({
  changeServiceActivation: vi.fn(),
  createService: vi.fn(),
  listServices: vi.fn(),
  updateService: vi.fn(),
}))
vi.mock('@/api/groups', () => ({
  createServiceGroup: vi.fn(),
  deleteServiceGroup: vi.fn(),
  listServiceGroups: vi.fn(),
  updateServiceGroup: vi.fn(),
}))
vi.mock('@/api/indexing', () => ({
  listActiveIndexingJobs: vi.fn(),
  listIndexingJobs: vi.fn(),
  requestReindex: vi.fn(),
}))

const global = {
  stubs: {
    RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
  },
}

beforeEach(() => {
  vi.mocked(listServiceGroups).mockResolvedValue([])
  vi.mocked(listActiveIndexingJobs).mockResolvedValue([])
})

function groupRow(wrapper: VueWrapper, groupName: string) {
  const row = wrapper
    .findAll('.group-node')
    .find((candidate) => candidate.get('.group-node__name').text() === groupName)
  if (!row) throw new Error(`No group found for ${groupName}`)
  return row
}

function serviceCard(wrapper: VueWrapper, serviceName: string) {
  const card = wrapper.findAll('.service-card').find((candidate) => candidate.text().includes(serviceName))
  if (!card) throw new Error(`No card found for ${serviceName}`)
  return card
}

function buttonWithText(wrapper: VueWrapper, text: string) {
  const button = wrapper.findAll('button').find((candidate) => candidate.text().includes(text))
  if (!button) throw new Error(`No button found containing ${text}`)
  return button
}

describe('ServicesView', () => {
  it('counts statuses within the search and keeps a selected zero-count filter until reset', async () => {
    vi.mocked(listServices).mockResolvedValue([
      catalogService({ id: 'source', name: 'Source', repositoryUrl: 'https://example.org/resources/source' }),
      catalogService({ id: 'api', name: 'Resource API', lastIndexingStatus: 'FAILED' }),
      catalogService({ id: 'consumer', name: 'Consumer', lastIndexingStatus: 'FAILED' }),
    ])
    const wrapper = mount(ServicesView, { global })
    await flushPromises()
    const search = wrapper.get('input[type=search]')
    const failed = wrapper.get('.catalog-statuses button[value=FAILED]')
    await search.setValue('resource')
    expect(failed.text()).toContain('1')
    await failed.trigger('click')
    expect(wrapper.get('.catalog-results [role=status]').text()).toContain('1 of 3')
    await search.setValue('/resources/')
    expect(failed.attributes('aria-pressed')).toBe('true')
    expect(failed.text()).toContain('0')
    expect(wrapper.findAll('.service-card')).toHaveLength(0)
    await search.setValue('api')
    await buttonWithText(wrapper, 'Reset filters').trigger('click')
    expect(search.element).toHaveProperty('value', '')
    expect(failed.attributes('aria-pressed')).toBe('false')
    expect(failed.text()).toContain('2')
    expect(wrapper.findAll('.service-card')).toHaveLength(3)
  })

  it('keeps the expanded catalog visible during a manual refresh', async () => {
    const refresh = deferred<CatalogService[]>()
    vi.mocked(listServices).mockResolvedValueOnce([catalogService()]).mockReturnValueOnce(refresh.promise)
    const wrapper = mount(ServicesView, { global })
    await flushPromises()
    await wrapper.get('.service-card__toggle').trigger('click')
    await wrapper.get('.catalog-refresh').trigger('click')
    expect(wrapper.get('.service-card__toggle').attributes('aria-expanded')).toBe('true')
    expect(wrapper.get('.catalog-refresh').element).toHaveProperty('disabled', true)
    refresh.resolve([catalogService({ name: 'Updated' })])
    await flushPromises()
    expect(wrapper.get('.service-card__name').text()).toBe('Updated')
    expect(wrapper.get('.service-card__toggle').attributes('aria-expanded')).toBe('true')
  })

  it('focuses the first invalid registration field when saving from the footer', async () => {
    vi.mocked(listServices).mockResolvedValue([])
    const wrapper = mount(ServicesView, { global, attachTo: document.body })
    await flushPromises()
    await buttonWithText(wrapper, 'Register first service').trigger('click')
    const form = wrapper.get('form.service-form')
    await form.get('input[name=name]').setValue('Source')
    const submit = form.get<HTMLButtonElement>('button[type=submit]')
    submit.element.focus()
    await form.trigger('submit')
    await flushPromises()
    expect(document.activeElement).toBe(form.get('input[name=repositoryUrl]').element)
    expect(createService).not.toHaveBeenCalled()
  })

  it('filters the catalog by indexing status and restores the full list', async () => {
    vi.mocked(listServices).mockResolvedValue([catalogService(), catalogService({
      id: 'failed', name: 'Consumer', lastIndexingStatus: 'FAILED',
    })])
    const wrapper = mount(ServicesView, { global })
    await flushPromises()
    const failed = wrapper.get('.catalog-statuses button[value=FAILED]')
    expect(failed.text()).toContain('1')
    await failed.trigger('click')
    expect(wrapper.findAll('.service-card__name').map(el => el.text())).toEqual(['Consumer'])
    await failed.trigger('click')
    expect(wrapper.findAll('.service-card')).toHaveLength(2)
  })

  it('combines repository or name search with status and keeps the group path visible', async () => {
    const group = serviceGroup({ id: 'group', name: 'Adapters', path: 'Platform / Adapters' })
    vi.mocked(listServiceGroups).mockResolvedValue([group])
    vi.mocked(listServices).mockResolvedValue([
      catalogService({ id: 'source', name: 'Source', repositoryUrl: 'https://example.org/input',
        groupId: group.id, groupPath: group.path, lastIndexingStatus: 'FAILED' }),
      catalogService({ name: 'Input consumer' }),
    ])
    const wrapper = mount(ServicesView, { global })
    await flushPromises()
    const search = wrapper.get('input[type=search]')
    await search.setValue('  INPUT ')
    expect(wrapper.findAll('.service-card')).toHaveLength(2)
    await wrapper.get('button[value=FAILED]').trigger('click')
    const card = wrapper.get('.service-card')
    expect(wrapper.findAll('.service-card')).toHaveLength(1)
    expect(card.get('.service-card__header').text()).toContain(group.path)
    expect(card.get('h2 a').attributes('href')).toBe('/services/source')
    await search.setValue('unmatched')
    expect(wrapper.text()).toContain('No matching services')
    await buttonWithText(wrapper, 'Reset filters').trigger('click')
    expect(wrapper.findAll('.group-node')).toHaveLength(1)
    expect(wrapper.findAll('.service-card')).toHaveLength(2)
  })

  it('shows a loading state and then the empty-catalog action', async () => {
    const catalog = deferred<CatalogService[]>()
    vi.mocked(listServices).mockReturnValue(catalog.promise)
    const wrapper = mount(ServicesView, { global })

    expect(wrapper.text()).toContain('Loading service catalog…')
    catalog.resolve([])
    await flushPromises()

    expect(wrapper.text()).toContain('No services yet')
    expect(wrapper.text()).toContain('Register first service')
    expect(wrapper.text()).toContain('0Total services')
  })

  it('keeps catalog cards collapsed until their header is expanded', async () => {
    const orders = catalogService()
    vi.mocked(listServices).mockResolvedValue([orders])
    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    const card = serviceCard(wrapper, 'Orders')
    const toggle = card.get('button.service-card__toggle')
    const body = card.get('.service-card__body')

    expect(card.text()).toContain('https://gitlab.example.com/platform/orders.git')
    expect(card.text()).toContain('main')
    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(toggle.attributes('aria-controls')).toBe(body.attributes('id'))
    expect(body.attributes('style')).toContain('display: none')

    await toggle.trigger('click')
    expect(toggle.attributes('aria-expanded')).toBe('true')
    expect(body.attributes('style')).not.toContain('display: none')

    await toggle.trigger('click')
    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(body.attributes('style')).toContain('display: none')
  })

  it('shows a catalog error and recovers through Try again', async () => {
    const retry = deferred<CatalogService[]>()
    vi.mocked(listServices)
      .mockRejectedValueOnce(new Error('GitLab catalog is offline.'))
      .mockReturnValueOnce(retry.promise)
    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toContain('Catalog unavailable')
    expect(wrapper.get('[role="alert"]').text()).toContain('GitLab catalog is offline.')

    await buttonWithText(wrapper, 'Try again').trigger('click')
    expect(wrapper.text()).toContain('Loading service catalog…')
    retry.resolve([])
    await flushPromises()
    expect(wrapper.text()).toContain('No services yet')
  })

  it('registers, edits, and manually reindexes a service from the catalog', async () => {
    const orders = catalogService()
    const source = catalogService({
      id: 'source',
      name: 'Source',
      repositoryUrl: 'https://gitlab.example.com/platform/source.git',
      providerProjectId: 202,
      indexedBranch: 'main',
      language: null,
      framework: null,
      frameworkVersion: null,
      buildTool: null,
      lastIndexedCommit: null,
      lastIndexingStatus: 'NOT_INDEXED',
    })
    const editedSource = catalogService({
      ...source,
      name: 'Source API',
      indexedBranch: 'release/2026',
      lastIndexingStatus: 'NOT_INDEXED',
    })
    const indexedSource = catalogService({
      ...editedSource,
      name: 'Source API',
      language: 'Kotlin',
      framework: 'Ktor',
      frameworkVersion: '3.2.1',
      buildTool: 'Gradle Kotlin DSL',
      lastIndexedCommit: 'feedface00112233',
      lastIndexingStatus: 'SUCCEEDED',
      updatedAt: '2026-07-26T09:35:00Z',
    })
    const activeJobs = deferred<IndexingJob[]>()
    vi.mocked(listServices)
      .mockResolvedValueOnce([orders])
      .mockResolvedValue([orders, indexedSource])
    vi.mocked(createService).mockResolvedValue(source)
    vi.mocked(updateService).mockResolvedValue(editedSource)
    vi.mocked(requestReindex).mockResolvedValue({ requestId: 'reindex-source', accepted: true })
    vi.mocked(listActiveIndexingJobs).mockReturnValue(activeJobs.promise)
    vi.mocked(changeServiceActivation).mockResolvedValue(orders)

    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    await buttonWithText(wrapper, 'Register service').trigger('click')
    const createForm = wrapper.get('form.service-form')
    await createForm.get('input[name="name"]').setValue('  Source  ')
    await createForm
      .get('input[name="repositoryUrl"]')
      .setValue('  https://gitlab.example.com/platform/source.git  ')
    await createForm.get('input[name="providerProjectId"]').setValue('202')
    await createForm.get('input[name="indexedBranch"]').setValue('main')
    expect(createForm.find('select[name="language"]').exists()).toBe(false)
    expect(createForm.find('select[name="framework"]').exists()).toBe(false)
    expect(createForm.text()).toContain(
      'Primary language and framework, framework version, and build tool are detected during indexing when evidence is sufficient.',
    )
    await createForm.trigger('submit')
    await flushPromises()

    expect(vi.mocked(createService)).toHaveBeenCalledWith({
      name: 'Source',
      provider: 'GITLAB',
      repositoryUrl: 'https://gitlab.example.com/platform/source.git',
      providerProjectId: 202,
      indexedBranch: 'main',
      groupId: null,
      active: true,
    })
    expect(wrapper.text()).toContain('Source was registered.')
    expect(serviceCard(wrapper, 'Source').text()).toContain('Not indexed')

    const sourceCard = serviceCard(wrapper, 'Source')
    const editButton = sourceCard.findAll('button').find((button) => button.text() === 'Edit')!
    await editButton.trigger('click')
    const editForm = wrapper.get('form.service-form')
    await editForm.get('input[name="name"]').setValue('Source API')
    await editForm.get('input[name="indexedBranch"]').setValue('release/2026')
    await editForm.trigger('submit')
    await flushPromises()

    expect(vi.mocked(updateService)).toHaveBeenCalledWith(
      'source',
      expect.objectContaining({ name: 'Source API', indexedBranch: 'release/2026' }),
    )
    expect(wrapper.text()).toContain('Source API was updated.')
    expect(serviceCard(wrapper, 'Source API').text()).toContain('release/2026')

    const editedCard = serviceCard(wrapper, 'Source API')
    const reindexButton = editedCard
      .findAll('button')
      .find((button) => button.text() === 'Index')!
    await reindexButton.trigger('click')
    await flushPromises()

    expect(vi.mocked(requestReindex)).toHaveBeenCalledWith('source')
    expect(wrapper.text()).toContain('Full indexing started for Source API.')
    expect(serviceCard(wrapper, 'Source API').text()).toContain('Pending')
    expect(serviceCard(wrapper, 'Source API').get('.status-badge').classes()).toContain(
      'status-badge--pending',
    )
    // One request answers for the whole catalog, however many services are indexing.
    expect(vi.mocked(listActiveIndexingJobs)).toHaveBeenCalledTimes(1)

    activeJobs.resolve([])
    await flushPromises()

    expect(serviceCard(wrapper, 'Source API').text()).toContain('Ready')
    expect(serviceCard(wrapper, 'Source API').text()).toContain('feedface00')
    expect(serviceCard(wrapper, 'Source API').text()).toContain('Kotlin')
    expect(serviceCard(wrapper, 'Source API').text()).toContain('Ktor')
    expect(serviceCard(wrapper, 'Source API').text()).toContain('3.2.1')
    expect(serviceCard(wrapper, 'Source API').text()).toContain('Gradle Kotlin DSL')
    expect(wrapper.text()).not.toContain('Full indexing started for Source API.')
    expect(
      serviceCard(wrapper, 'Source API')
        .findAll('button')
        .some((button) => button.text() === 'Reindex'),
    ).toBe(true)
    expect(serviceCard(wrapper, 'Source API').get('.status-badge').classes()).not.toContain(
      'status-badge--pending',
    )
  })

  it('shows live progress on a card and refreshes the catalog when the run ends', async () => {
    const pending = catalogService({
      lastIndexedCommit: 'oldcommit00000000',
      lastIndexingStatus: 'RUNNING',
    })
    const indexed = catalogService({
      language: 'C#',
      framework: 'Framework_With_Underscore',
      frameworkVersion: '9.0-preview.4',
      buildTool: 'MSBuild',
      lastIndexedCommit: 'abcdef9876543210',
      lastIndexingStatus: 'SUCCEEDED',
      updatedAt: '2026-07-26T09:36:00Z',
    })
    vi.mocked(listServices)
      .mockResolvedValueOnce([pending])
      .mockResolvedValueOnce([pending])
      .mockResolvedValue([indexed])
    vi.mocked(listActiveIndexingJobs)
      .mockResolvedValueOnce([
        indexingJob({
          id: 'job-running',
          status: 'RUNNING',
          totalFiles: 40,
          processedFiles: 10,
          skippedFiles: 0,
          finishedAt: null,
        }),
      ])
      .mockResolvedValue([])
    vi.useFakeTimers()
    try {
      const wrapper = mount(ServicesView, { global })
      await flushPromises()

      // The catalog no longer has to be opened card by card to see whether anything is happening.
      expect(serviceCard(wrapper, 'Orders').text()).toContain('Indexing: 25% · 10 of 40')
      expect(serviceCard(wrapper, 'Orders').get('[role="progressbar"]').attributes('aria-valuenow'))
        .toBe('25')
      expect(serviceCard(wrapper, 'Orders').get('.status-badge').classes()).toContain(
        'status-badge--indexing',
      )

      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
      await flushPromises()

      // The rows are re-read at the transitions, not on every tick of the poll.
      expect(serviceCard(wrapper, 'Orders').text()).toContain('Ready')
      expect(serviceCard(wrapper, 'Orders').text()).toContain('abcdef9876')
      expect(serviceCard(wrapper, 'Orders').text()).toContain('Framework_With_Underscore')
      expect(serviceCard(wrapper, 'Orders').find('[role="progressbar"]').exists()).toBe(false)
      expect(vi.mocked(listServices)).toHaveBeenCalledTimes(3)
    } finally {
      vi.useRealTimers()
    }
  })

  it('surfaces a run started elsewhere without a manual refresh', async () => {
    const idle = catalogService()
    const running = catalogService({ lastIndexingStatus: 'RUNNING' })
    vi.mocked(listServices).mockResolvedValueOnce([idle]).mockResolvedValue([running])
    vi.mocked(listActiveIndexingJobs)
      .mockResolvedValueOnce([])
      .mockResolvedValue([
        indexingJob({
          id: 'job-webhook',
          trigger: 'WEBHOOK',
          status: 'RUNNING',
          totalFiles: 40,
          processedFiles: 10,
          skippedFiles: 0,
          finishedAt: null,
        }),
      ])
    vi.useFakeTimers()
    try {
      const wrapper = mount(ServicesView, { global })
      await flushPromises()

      // An idle catalog reads nothing beyond the small active-jobs request.
      expect(serviceCard(wrapper, 'Orders').find('[role="progressbar"]').exists()).toBe(false)
      expect(vi.mocked(listServices)).toHaveBeenCalledTimes(1)

      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
      await flushPromises()

      // A push to the repository starts an index nobody asked for from this page; the catalog
      // has to show it without the operator reloading first.
      expect(serviceCard(wrapper, 'Orders').text()).toContain('Indexing: 25% · 10 of 40')
      expect(vi.mocked(listServices)).toHaveBeenCalledTimes(2)
    } finally {
      vi.useRealTimers()
    }
  })

  it('clears the projection notice on a card once the catalog reports it ready', async () => {
    const pending = catalogService({
      lastIndexingStatus: 'RUNNING',
      architectureProjectionStatus: 'PENDING',
      architectureProjectionCommit: null,
    })
    const ready = catalogService({
      lastIndexedCommit: 'abcdef9876543210',
      lastIndexingStatus: 'SUCCEEDED',
      architectureProjectionStatus: 'READY',
      architectureProjectionCommit: 'abcdef9876543210',
    })
    const finished = deferred<IndexingJob[]>()
    vi.mocked(listServices).mockResolvedValueOnce([pending]).mockResolvedValue([ready])
    vi.mocked(listActiveIndexingJobs).mockReturnValue(finished.promise)


    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    expect(serviceCard(wrapper, 'Orders').text()).toContain(
      'The architecture projection is updating.',
    )

    finished.resolve([])
    await flushPromises()

    expect(serviceCard(wrapper, 'Orders').text()).not.toContain('The architecture projection')
  })

  it('opens the failure details from the error badge on a failed card', async () => {
    const failed = catalogService({ lastIndexingStatus: 'FAILED' })
    vi.mocked(listServices).mockResolvedValue([failed])
    vi.mocked(listIndexingJobs).mockResolvedValue([
      indexingJob({
        id: 'job-failed',
        status: 'FAILED',
        failureSummary: 'SOURCE_ACCESS_DENIED',
        failureDetail:
          'SourceClientException: GET https://***@github.com/owner/app rejected with 403\n'
          + '\tat kz.kazdream.archmind.source.infrastructure.github.RestClientGitHubClient.compare'
          + '(RestClientGitHubClient.java:118)',
        attemptCount: 3,
        failedFiles: 2,
        durationMillis: 95_000,
      }),
      indexingJob({ id: 'job-ok' }),
    ])
    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    const badge = serviceCard(wrapper, 'Orders').get('button.status-badge--interactive')
    expect(badge.text()).toBe('Failed')
    await badge.trigger('click')
    await flushPromises()

    expect(vi.mocked(listIndexingJobs)).toHaveBeenCalledWith('orders', 20)
    const dialog = wrapper.get('dialog.failure-dialog')
    expect(dialog.text()).toContain('Indexing failed')
    expect(dialog.text()).toContain('The provider denied access to the repository.')
    expect(dialog.text()).toContain('Check the access token and its repository permissions.')
    expect(dialog.text()).toContain('SOURCE_ACCESS_DENIED')
    expect(dialog.text()).toContain('job-failed')
    expect(dialog.text()).toContain('1m 35s')
    expect(dialog.get('.failure-trace__text').text()).toContain(
      'SourceClientException: GET https://***@github.com/owner/app rejected with 403',
    )
    expect(dialog.get('.failure-trace__text').text()).toContain('RestClientGitHubClient.java:118')
    expect(dialog.findAll('.failure-log li')).toHaveLength(2)

    await buttonWithText(wrapper, 'Close').trigger('click')
    await flushPromises()
    expect(wrapper.find('dialog.failure-dialog').exists()).toBe(false)
  })

  it('automatically dismisses activation notices', async () => {
    vi.useFakeTimers()
    try {
      const service = catalogService()
      vi.mocked(listServices).mockResolvedValue([service])
      vi.mocked(changeServiceActivation).mockResolvedValue({
        ...service,
        active: false,
      })
      const wrapper = mount(ServicesView, { global })
      await flushPromises()

      await buttonWithText(wrapper, 'Deactivate').trigger('click')
      await flushPromises()

      expect(wrapper.text()).toContain('Orders is now inactive.')

      vi.advanceTimersByTime(5_000)
      await flushPromises()

      expect(wrapper.text()).not.toContain('Orders is now inactive.')
    } finally {
      vi.useRealTimers()
    }
  })

  it('brings a save error into focus when the server returns no field errors', async () => {
    vi.mocked(listServices).mockResolvedValue([])
    vi.mocked(createService).mockRejectedValueOnce(new Error('Repository unavailable'))
    const wrapper = mount(ServicesView, { global, attachTo: document.body })
    await flushPromises()
    await buttonWithText(wrapper, 'Register first service').trigger('click')
    const form = wrapper.get('form.service-form')
    await form.get('input[name=name]').setValue('Source')
    await form.get('input[name=repositoryUrl]').setValue('https://example.org/source')
    await form.trigger('submit')
    await flushPromises()
    expect(document.activeElement).toBe(form.get('[role=alert]').element)
  })

  it('renders backend validation messages beside the rejected fields', async () => {
    vi.mocked(listServices).mockResolvedValue([])
    vi.mocked(createService).mockRejectedValue(
      new ApiClientError(422, 'VALIDATION_ERROR', 'Please correct the highlighted fields.', {
        name: 'A service with this name already exists.',
        indexedBranch: 'The branch does not exist in GitLab.',
      }),
    )
    const wrapper = mount(ServicesView, { global, attachTo: document.body })
    await flushPromises()

    await buttonWithText(wrapper, 'Register first service').trigger('click')
    const form = wrapper.get('form.service-form')
    await form.get('input[name="name"]').setValue('Orders')
    await form
      .get('input[name="repositoryUrl"]')
      .setValue('https://gitlab.example.com/platform/orders.git')
    await form.get('input[name="providerProjectId"]').setValue('101')
    await form.trigger('submit')
    await flushPromises()

    expect(wrapper.get('.form-alert').text()).toBe('Please correct the highlighted fields.')
    expect(wrapper.text()).toContain('A service with this name already exists.')
    expect(wrapper.text()).toContain('The branch does not exist in GitLab.')
    expect(form.get('input[name="name"]').attributes('aria-invalid')).toBe('true')
    expect(form.get('input[name="indexedBranch"]').attributes('aria-invalid')).toBe('true')
    expect(document.activeElement).toBe(form.get('input[name=name]').element)
  })

  it('registers a GitHub repository and lets the backend resolve its project id', async () => {
    const consumer = catalogService({
      id: 'consumer',
      name: 'Consumer',
      provider: 'GITHUB',
      repositoryUrl: 'https://github.com/owner/consumer.git',
      providerProjectId: 909,
      language: null,
      framework: null,
      frameworkVersion: null,
      buildTool: null,
      lastIndexedCommit: null,
      lastIndexingStatus: 'NOT_INDEXED',
    })
    vi.mocked(listServices).mockResolvedValue([])
    vi.mocked(createService).mockResolvedValue(consumer)

    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    await buttonWithText(wrapper, 'Register first service').trigger('click')
    const form = wrapper.get('form.service-form')
    await form.get('input[name="name"]').setValue('Consumer')
    await form.get('select[name="provider"]').setValue('GITHUB')
    await form.get('input[name="repositoryUrl"]').setValue('https://github.com/owner/consumer.git')
    await form.get('input[name="indexedBranch"]').setValue('main')
    await form.trigger('submit')
    await flushPromises()

    expect(vi.mocked(createService)).toHaveBeenCalledWith({
      name: 'Consumer',
      provider: 'GITHUB',
      repositoryUrl: 'https://github.com/owner/consumer.git',
      providerProjectId: null,
      indexedBranch: 'main',
      groupId: null,
      active: true,
    })
    expect(serviceCard(wrapper, 'Consumer').text()).toContain('GitHub')
    expect(serviceCard(wrapper, 'Consumer').text()).toContain(
      'Properties are not detected yet',
    )
  })

  it('registers a Gitea repository and renders the Gitea provider label', async () => {
    const worker = catalogService({
      id: 'worker',
      name: 'Worker',
      provider: 'GITEA',
      repositoryUrl: 'https://gitea.example.com/owner/worker.git',
      providerProjectId: 77,
      language: null,
      framework: null,
      frameworkVersion: null,
      buildTool: null,
      lastIndexedCommit: null,
      lastIndexingStatus: 'NOT_INDEXED',
    })
    vi.mocked(listServices).mockResolvedValue([])
    vi.mocked(createService).mockResolvedValue(worker)

    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    await buttonWithText(wrapper, 'Register first service').trigger('click')
    const form = wrapper.get('form.service-form')
    await form.get('input[name="name"]').setValue('Worker')
    await form.get('select[name="provider"]').setValue('GITEA')
    expect(form.get('input[name="repositoryUrl"]').attributes('placeholder')).toBe(
      'https://gitea.example.com/owner/repository.git',
    )
    await form.get('input[name="repositoryUrl"]').setValue('https://gitea.example.com/owner/worker.git')
    await form.get('input[name="indexedBranch"]').setValue('main')
    await form.trigger('submit')
    await flushPromises()

    expect(vi.mocked(createService)).toHaveBeenCalledWith({
      name: 'Worker',
      provider: 'GITEA',
      repositoryUrl: 'https://gitea.example.com/owner/worker.git',
      providerProjectId: null,
      indexedBranch: 'main',
      groupId: null,
      active: true,
    })
    expect(serviceCard(wrapper, 'Worker').text()).toContain('Gitea')
  })

  it('nests services under their group and collapses a group with its subgroups', async () => {
    const platform = serviceGroup({ id: 'platform', name: 'Platform', path: 'platform' })
    const billing = serviceGroup({
      id: 'billing',
      name: 'Billing',
      path: 'platform/billing',
      parentGroupId: 'platform',
    })
    vi.mocked(listServiceGroups).mockResolvedValue([platform, billing])
    vi.mocked(listServices).mockResolvedValue([
      catalogService({ groupId: 'billing', groupPath: 'platform/billing' }),
      catalogService({ id: 'legacy', name: 'Legacy', providerProjectId: 303 }),
    ])

    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    const platformRow = groupRow(wrapper, 'Platform')
    expect(platformRow.get('.group-node__counts').text()).toContain('1 service')
    expect(platformRow.get('.group-node__counts').text()).not.toContain('1 services')
    expect(groupRow(wrapper, 'Billing').text()).toContain('platform/billing')
    expect(platformRow.get('.group-node__body').findAll('.service-card')).toHaveLength(1)
    expect(wrapper.get('.ungrouped-block').text()).toContain('Legacy')
    expect(wrapper.text()).toContain('2Groups')

    const toggle = platformRow.get('button.group-node__toggle')
    expect(toggle.attributes('aria-expanded')).toBe('true')
    await toggle.trigger('click')

    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(platformRow.get('.group-node__body').attributes('style')).toContain('display: none')
  })

  it('creates a subgroup from a group row and refreshes the tree', async () => {
    const platform = serviceGroup({ id: 'platform', name: 'Platform', path: 'platform' })
    const billing = serviceGroup({
      id: 'billing',
      name: 'Billing',
      path: 'platform/billing',
      parentGroupId: 'platform',
    })
    vi.mocked(listServices).mockResolvedValue([])
    vi.mocked(listServiceGroups)
      .mockResolvedValueOnce([platform])
      .mockResolvedValueOnce([platform, billing])
    vi.mocked(createServiceGroup).mockResolvedValue(billing)

    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    await groupRow(wrapper, 'Platform').get('button.text-button').trigger('click')
    const form = wrapper.get('form.service-form')
    expect(form.get<HTMLSelectElement>('select[name="parentGroupId"]').element.value).toBe(
      'platform',
    )
    await form.get('input[name="name"]').setValue('Billing')
    await form.trigger('submit')
    await flushPromises()

    expect(vi.mocked(createServiceGroup)).toHaveBeenCalledWith({
      name: 'Billing',
      parentGroupId: 'platform',
    })
    expect(wrapper.text()).toContain('Group Billing was created.')
    expect(groupRow(wrapper, 'Billing').exists()).toBe(true)
  })

  it('assigns a service to a group when it is registered', async () => {
    const platform = serviceGroup({ id: 'platform', name: 'Platform', path: 'platform' })
    vi.mocked(listServiceGroups).mockResolvedValue([platform])
    vi.mocked(listServices).mockResolvedValue([])
    vi.mocked(createService).mockResolvedValue(
      catalogService({ groupId: 'platform', groupPath: 'platform' }),
    )

    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    await buttonWithText(wrapper, 'Register service').trigger('click')
    const form = wrapper.get('form.service-form')
    await form.get('input[name="name"]').setValue('Orders')
    await form
      .get('input[name="repositoryUrl"]')
      .setValue('https://gitlab.example.com/platform/orders.git')
    await form.get('select[name="groupId"]').setValue('platform')
    await form.trigger('submit')
    await flushPromises()

    expect(vi.mocked(createService)).toHaveBeenCalledWith(
      expect.objectContaining({ groupId: 'platform' }),
    )
    expect(groupRow(wrapper, 'Platform').text()).toContain('Orders')
  })

  it('reports a group that still holds services instead of deleting it', async () => {
    const platform = serviceGroup({ id: 'platform', name: 'Platform', path: 'platform' })
    vi.mocked(listServiceGroups).mockResolvedValue([platform])
    vi.mocked(listServices).mockResolvedValue([
      catalogService({ groupId: 'platform', groupPath: 'platform' }),
    ])
    vi.mocked(deleteServiceGroup).mockRejectedValue(
      new ApiClientError(409, 'GROUP_NOT_EMPTY', 'Move the services out of this group first.'),
    )

    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    const deleteButton = groupRow(wrapper, 'Platform')
      .findAll('button.text-button')
      .find((button) => button.text() === 'Delete')!
    await deleteButton.trigger('click')
    await flushPromises()

    expect(vi.mocked(deleteServiceGroup)).toHaveBeenCalledWith('platform')
    expect(wrapper.get('[role="alert"]').text()).toContain(
      'Move the services out of this group first.',
    )
    expect(groupRow(wrapper, 'Platform').exists()).toBe(true)
  })

  it('renames a group and keeps its services listed under the new name', async () => {
    const platform = serviceGroup({ id: 'platform', name: 'Platform', path: 'platform' })
    const renamed = serviceGroup({ id: 'platform', name: 'Core', path: 'core' })
    vi.mocked(listServiceGroups)
      .mockResolvedValueOnce([platform])
      .mockResolvedValueOnce([renamed])
    vi.mocked(listServices).mockResolvedValue([
      catalogService({ groupId: 'platform', groupPath: 'core' }),
    ])
    vi.mocked(updateServiceGroup).mockResolvedValue(renamed)

    const wrapper = mount(ServicesView, { global })
    await flushPromises()

    const editButton = groupRow(wrapper, 'Platform')
      .findAll('button.text-button')
      .find((button) => button.text() === 'Edit')!
    await editButton.trigger('click')
    const form = wrapper.get('form.service-form')
    await form.get('input[name="name"]').setValue('Core')
    await form.trigger('submit')
    await flushPromises()

    expect(vi.mocked(updateServiceGroup)).toHaveBeenCalledWith('platform', {
      name: 'Core',
      parentGroupId: null,
    })
    expect(wrapper.text()).toContain('Group Core was updated.')
    expect(groupRow(wrapper, 'Core').text()).toContain('Orders')
  })
})
