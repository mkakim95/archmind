import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { generateDiagram } from '@/api/diagram'
import { deleteService, getService, listServices } from '@/api/catalog'
import {
  cancelIndexingJob,
  getIndexingJob,
  getServiceStatus,
  listIndexingJobs,
  requestReindex,
} from '@/api/indexing'
import type { VerifiedDiagram } from '@/api/types'
import { POLL_INTERVAL_MS } from '@/composables/useBoundedPoll'
import ServiceDetailsView from '@/views/ServiceDetailsView.vue'
import { catalogService, deferred, indexingJob, sourceEvidence } from './fixtures'

const routerPush = vi.hoisted(() => vi.fn())

vi.mock('vue-router', () => ({
  RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
  useRoute: () => ({ params: { id: 'orders' } }),
  useRouter: () => ({ push: routerPush }),
}))
vi.mock('@/api/catalog', () => ({
  deleteService: vi.fn(),
  getService: vi.fn(),
  listServices: vi.fn(),
}))
vi.mock('@/api/diagram', () => ({ generateDiagram: vi.fn() }))
vi.mock('@/api/indexing', () => ({
  cancelIndexingJob: vi.fn(),
  getIndexingJob: vi.fn(),
  getServiceStatus: vi.fn(),
  listIndexingJobs: vi.fn(),
  requestReindex: vi.fn(),
}))

const MermaidDiagramStub = defineComponent({
  props: ['diagram'],
  template: '<div data-testid="service-diagram">{{ diagram.mermaid }}</div>',
})

const global = {
  stubs: {
    MermaidDiagram: MermaidDiagramStub,
  },
}

function architectureDiagram(): VerifiedDiagram {
  return {
    type: 'COMBINED',
    mermaid: 'flowchart LR\n  Orders --> Billing',
    truncated: false,
    links: [],
    evidence: [sourceEvidence()],
    nodes: [
      { id: 'orders-node', serviceId: 'orders', type: 'SERVICE', label: 'Orders', evidenceIds: [] },
      { id: 'billing-node', serviceId: 'billing', type: 'SERVICE', label: 'Billing', evidenceIds: [] },
      {
        id: 'billing-api-resource',
        serviceId: null,
        participatingServiceIds: ['orders', 'billing'],
        type: 'API_ENDPOINT',
        label: 'GET /billing',
        evidenceIds: [],
      },
      { id: 'api-node', serviceId: 'orders', type: 'API_ENDPOINT', label: 'GET /orders/{id}', evidenceIds: [] },
      { id: 'topic-node', serviceId: 'orders', type: 'KAFKA_TOPIC', label: 'orders.created', evidenceIds: [] },
      { id: 'table-node', serviceId: 'orders', type: 'DATABASE_TABLE', label: 'order_items', evidenceIds: [] },
    ],
    edges: [
      { id: 'api-edge', serviceId: 'orders', sourceNodeId: 'orders-node', targetNodeId: 'api-node', type: 'EXPOSES_API', evidenceIds: ['evidence-1'] },
      { id: 'event-edge', serviceId: 'orders', sourceNodeId: 'orders-node', targetNodeId: 'topic-node', type: 'PRODUCES_EVENT', evidenceIds: ['evidence-1'] },
      { id: 'table-edge', serviceId: 'orders', sourceNodeId: 'orders-node', targetNodeId: 'table-node', type: 'WRITES_TABLE', evidenceIds: ['evidence-1'] },
      { id: 'http-edge', serviceId: 'orders', sourceNodeId: 'orders-node', targetNodeId: 'billing-api-resource', type: 'CALLS_HTTP', evidenceIds: ['evidence-1'] },
      { id: 'billing-exposure', serviceId: 'billing', sourceNodeId: 'billing-api-resource', targetNodeId: 'billing-node', type: 'EXPOSES_API', evidenceIds: ['evidence-1'] },
    ],
  }
}

describe('ServiceDetailsView', () => {
  beforeEach(() => {
    routerPush.mockReset()
    vi.mocked(deleteService).mockReset()
    vi.mocked(requestReindex).mockResolvedValue({ requestId: 'job-new', accepted: true })
  })

  it('shows service metadata and each verified architecture section', async () => {
    const orders = catalogService()
    const billing = catalogService({ id: 'billing', name: 'Billing', providerProjectId: 102 })
    vi.mocked(getService).mockResolvedValue(orders)
    vi.mocked(listServices).mockResolvedValue([orders, billing])
    vi.mocked(listIndexingJobs).mockResolvedValue([indexingJob()])
    vi.mocked(generateDiagram).mockResolvedValue(architectureDiagram())

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    expect(wrapper.text()).toContain('Orders')
    expect(wrapper.get('.detected-properties').text()).toContain('LanguageJava')
    expect(wrapper.get('.detected-properties').text()).toContain('FrameworkSpring Boot 3.5.4')
    expect(wrapper.get('.detected-properties').text()).not.toContain('Framework version')
    expect(wrapper.get('.detected-properties').text()).toContain('Build toolMaven')
    expect(wrapper.text()).toContain('0123456789')
    expect(wrapper.text()).toContain('Completed')
    expect(wrapper.text()).toContain('Detected APIs')
    expect(wrapper.text()).toContain('GET/orders/{id}')
    expect(wrapper.text()).toContain('Kafka relations')
    expect(wrapper.text()).toContain('orders.created')
    expect(wrapper.text()).toContain('Database tables')
    expect(wrapper.text()).toContain('order_items')
    expect(wrapper.text()).toContain('Service dependencies')
    expect(wrapper.text()).toContain('Billing')
    expect(wrapper.findAll('.architecture-card').map((card) => card.attributes('href'))).toEqual([
      '/services/orders/apis',
      '/services/orders/tables',
      '/services/orders/events',
      '/services/orders/dependencies',
    ])
    expect(wrapper.find('[data-testid="service-diagram"]').exists()).toBe(false)
    expect(wrapper.get('button.button--accent').text()).toContain('Reindex')
    expect(vi.mocked(generateDiagram)).toHaveBeenNthCalledWith(1, {
      question: 'Show the complete verified architecture for Orders',
      serviceIds: ['orders'],
      type: 'COMBINED',
    })
    expect(vi.mocked(generateDiagram)).toHaveBeenNthCalledWith(2, {
      question: 'Show verified HTTP dependencies for Orders',
      serviceIds: ['orders', 'billing'],
      type: 'REST',
    })
  })

  it('labels the first manual run as Index until a commit has been indexed', async () => {
    const service = catalogService({
      language: null,
      framework: null,
      frameworkVersion: null,
      buildTool: null,
      lastIndexedCommit: null,
      lastIndexingStatus: 'NOT_INDEXED',
    })
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValue([])
    vi.mocked(generateDiagram).mockResolvedValue(null)

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    expect(wrapper.get('button.button--accent').text()).toBe('Index')
  })

  it('polls an active job and replaces running metadata when the job completes', async () => {
    const runningService = catalogService({
      lastIndexedCommit: 'oldcommit00000000',
      lastIndexingStatus: 'RUNNING',
    })
    const succeededService = catalogService({
      language: 'Kotlin',
      framework: 'Micronaut',
      frameworkVersion: '4.9.2',
      buildTool: 'Gradle',
      lastIndexedCommit: 'feedface00112233',
      lastIndexingStatus: 'SUCCEEDED',
      updatedAt: '2026-07-22T10:00:00Z',
    })
    const runningJob = indexingJob({
      status: 'RUNNING',
      totalFiles: 20,
      processedFiles: 5,
      skippedFiles: 0,
      finishedAt: null,
    })
    const completedJob = indexingJob({
      status: 'COMPLETED',
      targetCommit: 'feedface00112233',
      totalFiles: 20,
      processedFiles: 18,
      skippedFiles: 2,
    })
    const nextPoll = deferred<typeof completedJob>()
    vi.mocked(getService)
      .mockResolvedValueOnce(runningService)
      .mockResolvedValueOnce(succeededService)
    vi.mocked(listServices).mockResolvedValue([runningService])
    vi.mocked(listIndexingJobs)
      .mockResolvedValueOnce([runningJob])
      .mockResolvedValueOnce([completedJob])
    vi.mocked(getIndexingJob).mockReturnValue(nextPoll.promise)
    vi.mocked(getServiceStatus).mockResolvedValue({
      serviceId: 'orders',
      active: true,
      automaticIndexingAvailable: true,
      language: 'Kotlin',
      framework: 'Micronaut',
      frameworkVersion: '4.9.2',
      buildTool: 'Gradle',
      lastIndexedCommit: 'feedface00112233',
      lastIndexingStatus: 'SUCCEEDED',
      updatedAt: '2026-07-22T10:00:00Z',
    })
    vi.mocked(generateDiagram).mockResolvedValue(null)

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    expect(wrapper.text()).toContain('Indexing')
    expect(wrapper.text()).toContain('25% · 5 processed')
    expect(vi.mocked(getIndexingJob)).toHaveBeenCalledWith('orders', 'job-1')

    nextPoll.resolve(completedJob)
    await flushPromises()
    await flushPromises()

    expect(wrapper.text()).toContain('Completed')
    expect(wrapper.text()).toContain('100% · 18 processed · 2 skipped')
    expect(wrapper.text()).toContain('feedface00')
    expect(wrapper.get('.detected-properties').text()).toContain('Kotlin')
    expect(wrapper.get('.detected-properties').text()).toContain('Micronaut')
    expect(wrapper.get('.detected-properties').text()).toContain('4.9.2')
    expect(wrapper.get('.detected-properties').text()).toContain('Gradle')
    expect(vi.mocked(getServiceStatus)).toHaveBeenCalledWith('orders')
    expect(vi.mocked(getService)).toHaveBeenCalledTimes(2)
    expect(vi.mocked(listIndexingJobs)).toHaveBeenCalledTimes(2)
  })

  it('re-reads the service row at a transition instead of on every tick', async () => {
    const service = catalogService({ lastIndexingStatus: 'RUNNING' })
    const runningJob = indexingJob({
      status: 'RUNNING',
      totalFiles: 20,
      processedFiles: 5,
      finishedAt: null,
    })
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValue([runningJob])
    vi.mocked(getIndexingJob).mockResolvedValue(runningJob)
    vi.mocked(getServiceStatus).mockResolvedValue({
      serviceId: 'orders',
      active: true,
      automaticIndexingAvailable: true,
      language: service.language,
      framework: service.framework,
      frameworkVersion: service.frameworkVersion,
      buildTool: service.buildTool,
      lastIndexedCommit: service.lastIndexedCommit,
      lastIndexingStatus: 'RUNNING',
      updatedAt: '2026-07-22T10:05:00Z',
    })
    vi.mocked(generateDiagram).mockResolvedValue(null)
    vi.useFakeTimers()
    try {
      mount(ServiceDetailsView, { global })
      await flushPromises()
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 3)
      await flushPromises()

      // The polled job is already a live status. Asking for the service row beside every tick
      // doubled the traffic of a page that is watched for the whole length of a run.
      expect(vi.mocked(getIndexingJob).mock.calls.length).toBeGreaterThan(1)
      expect(vi.mocked(getServiceStatus)).not.toHaveBeenCalled()
    } finally {
      vi.useRealTimers()
    }
  })

  it('stops a running index only after confirmation and keeps watching it wind down', async () => {
    const service = catalogService({ lastIndexingStatus: 'RUNNING' })
    const runningJob = indexingJob({
      status: 'RUNNING',
      totalFiles: 20,
      processedFiles: 5,
      skippedFiles: 0,
      finishedAt: null,
    })
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValue([runningJob])
    vi.mocked(getIndexingJob).mockReturnValue(deferred<typeof runningJob>().promise)
    vi.mocked(generateDiagram).mockResolvedValue(null)
    vi.mocked(cancelIndexingJob).mockResolvedValue({
      jobId: runningJob.id,
      outcome: 'CANCELLATION_REQUESTED',
      status: 'RUNNING',
    })

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    await wrapper.get('[data-testid="cancel-indexing"]').trigger('click')
    const dialog = wrapper.findAll('dialog.confirmation-dialog')[0]!
    expect(dialog.text()).toContain('Stop indexing Orders?')
    expect(vi.mocked(cancelIndexingJob)).not.toHaveBeenCalled()

    await dialog.get('[data-testid="confirm-cancel-indexing"]').trigger('click')
    await flushPromises()

    // A running job owns a half-written index, so the request is only a request: the run reports
    // itself as stopped once it has actually stopped.
    expect(vi.mocked(cancelIndexingJob)).toHaveBeenCalledWith('orders', 'job-1')
    expect(wrapper.text()).toContain('The run will stop at its next file.')
  })

  it('hides the stop action once the run is past the point of stopping', async () => {
    const service = catalogService({ lastIndexingStatus: 'EMBEDDING_PENDING' })
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValue([
      indexingJob({ status: 'EMBEDDING_PENDING', finishedAt: null }),
    ])
    vi.mocked(getIndexingJob).mockReturnValue(deferred<never>().promise)
    vi.mocked(generateDiagram).mockResolvedValue(null)

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    expect(wrapper.find('[data-testid="cancel-indexing"]').exists()).toBe(false)
  })

  it('opens the failure details of a failed job from the history list', async () => {
    const service = catalogService({ lastIndexingStatus: 'FAILED' })
    const failedJob = indexingJob({
      id: 'job-failed',
      status: 'FAILED',
      failureSummary: 'INDEXING_FAILURE:IllegalStateException',
      failureDetail: null,
    })
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValue([failedJob])
    vi.mocked(generateDiagram).mockResolvedValue(null)

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    await wrapper.get('.job-list button.status-badge--interactive').trigger('click')
    await flushPromises()

    const dialog = wrapper.get('dialog.failure-dialog')
    expect(dialog.text()).toContain('Indexing stopped on an unhandled error.')
    expect(dialog.text()).toContain('INDEXING_FAILURE')
    expect(dialog.text()).toContain('IllegalStateException')
    expect(dialog.text()).toContain('job-failed')
    expect(dialog.get('.failure-trace__missing').text()).toContain(
      'This job recorded no exception text',
    )
  })

  it('reports the context pass and the excluded files instead of sitting at zero', async () => {
    const service = catalogService({ lastIndexingStatus: 'RUNNING' })
    const contextJob = indexingJob({
      status: 'RUNNING',
      totalFiles: 800,
      processedFiles: 0,
      skippedFiles: 0,
      deletedFiles: 0,
      failedFiles: 0,
      excludedFiles: 4_200,
      contextTotalFiles: 40,
      contextReadFiles: 10,
      finishedAt: null,
    })
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValue([contextJob])
    vi.mocked(getIndexingJob).mockReturnValue(deferred<typeof contextJob>().promise)
    vi.mocked(generateDiagram).mockResolvedValue(null)

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    // No file counter has moved yet, so without the context pass this run reads as stuck.
    expect(wrapper.get('.indexing-progress__copy').text()).toContain(
      'Reading repository context: 25% · 10 of 40 files',
    )
    // The bar fills twice — once per pass — so the pass it is showing has to be named.
    expect(wrapper.get('.indexing-progress__phase').text()).toBe('Pass 1 of 2')
    expect(wrapper.get('.job-progress-copy').text()).not.toContain('0 processed')
    expect(wrapper.get('.progress-track').classes()).toContain('progress-track--context')
    expect(wrapper.get('.progress-track').attributes('aria-valuenow')).toBe('25')
    expect(wrapper.get('.progress-track span').attributes('style')).toContain('width: 25%')
    expect(wrapper.get('.job-excluded').text()).toContain(
      '4200 files were excluded by the indexing rules',
    )
  })

  it('surfaces the files a successful job lost and explains them on demand', async () => {
    const service = catalogService()
    const partialJob = indexingJob({
      id: 'job-partial',
      status: 'COMPLETED',
      totalFiles: 100,
      processedFiles: 90,
      skippedFiles: 3,
      deletedFiles: 0,
      failedFiles: 7,
    })
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValue([partialJob])
    vi.mocked(generateDiagram).mockResolvedValue(null)

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    expect(wrapper.get('.job-progress-copy').text()).toContain('7 failed')
    expect(wrapper.get('.job-partial').text()).toContain(
      '7 files could not be parsed and are missing from the index',
    )
    expect(wrapper.get('.job-list__files--failed').text()).toContain('7 failed')

    await wrapper.get('.job-list button.status-badge--interactive').trigger('click')
    await flushPromises()

    const dialog = wrapper.get('dialog.failure-dialog')
    expect(dialog.text()).toContain('Indexed with missing files')
    expect(dialog.text()).toContain('7 of 100 files could not be parsed')
    expect(dialog.text()).toContain('90 processed · 3 skipped · 0 deleted · 7 failed')
    expect(dialog.find('.failure-trace').exists()).toBe(false)
    expect(dialog.text()).not.toContain('The job recorded no reason')
  })

  it('stops polling and shows a queued job as superseded by a full reindex', async () => {
    const service = catalogService({ lastIndexingStatus: 'PENDING' })
    const queuedJob = indexingJob({
      type: 'INCREMENTAL',
      trigger: 'WEBHOOK',
      status: 'ACCEPTED',
      startedAt: null,
      finishedAt: null,
      claimAt: null,
      heartbeatAt: null,
    })
    const supersededJob = indexingJob({
      ...queuedJob,
      status: 'SUPERSEDED',
      finishedAt: '2026-07-22T10:05:00Z',
      failureSummary: 'SUPERSEDED_BY_FULL_REINDEX',
    })
    const nextPoll = deferred<typeof supersededJob>()
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs)
      .mockResolvedValueOnce([queuedJob])
      .mockResolvedValueOnce([supersededJob])
    vi.mocked(getIndexingJob).mockReturnValue(nextPoll.promise)
    vi.mocked(getServiceStatus).mockResolvedValue({
      serviceId: 'orders',
      active: true,
      automaticIndexingAvailable: true,
      language: service.language,
      framework: service.framework,
      frameworkVersion: service.frameworkVersion,
      buildTool: service.buildTool,
      lastIndexedCommit: service.lastIndexedCommit,
      lastIndexingStatus: 'PENDING',
      updatedAt: '2026-07-22T10:05:00Z',
    })
    vi.mocked(generateDiagram).mockResolvedValue(null)

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    expect(wrapper.get('.current-job .status-badge').text()).toContain('Queued')
    expect(vi.mocked(getIndexingJob)).toHaveBeenCalledTimes(1)

    nextPoll.resolve(supersededJob)
    await flushPromises()
    await flushPromises()

    const status = wrapper.get('.current-job .status-badge')
    expect(status.text()).toContain('Superseded')
    expect(status.classes()).toContain('status-badge--neutral')
    expect(wrapper.text()).toContain('SUPERSEDED_BY_FULL_REINDEX')
    expect(wrapper.get('button.button--accent').text()).toContain('Reindex')
    expect(wrapper.get('button.button--accent').attributes('disabled')).toBeUndefined()
    expect(vi.mocked(getIndexingJob)).toHaveBeenCalledTimes(1)
    expect(vi.mocked(getServiceStatus)).toHaveBeenCalledWith('orders')
    expect(vi.mocked(listIndexingJobs)).toHaveBeenCalledTimes(2)
  })

  it('removes the service only after explicit confirmation and returns to the catalog', async () => {
    const service = catalogService()
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValue([])
    vi.mocked(generateDiagram).mockResolvedValue(null)
    vi.mocked(deleteService).mockResolvedValue()

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    await wrapper.get('[data-testid="remove-service"]').trigger('click')

    const dialog = wrapper.get('dialog.confirmation-dialog')
    expect(dialog.attributes('open')).toBeDefined()
    expect(dialog.text()).toContain('Remove Orders?')
    expect(dialog.text()).toContain('The repository itself is not changed.')
    expect(vi.mocked(deleteService)).not.toHaveBeenCalled()

    await dialog.get('[data-testid="confirm-remove-service"]').trigger('click')
    await flushPromises()

    expect(vi.mocked(deleteService)).toHaveBeenCalledOnce()
    expect(vi.mocked(deleteService)).toHaveBeenCalledWith('orders')
    expect(routerPush).toHaveBeenCalledWith('/services')
    expect(dialog.attributes('open')).toBeUndefined()
  })

  it('keeps the confirmation open and reports a failed removal', async () => {
    const service = catalogService()
    vi.mocked(getService).mockResolvedValue(service)
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValue([])
    vi.mocked(generateDiagram).mockResolvedValue(null)
    vi.mocked(deleteService).mockRejectedValue(new Error('Removal is temporarily unavailable'))

    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()

    await wrapper.get('[data-testid="remove-service"]').trigger('click')
    await wrapper.get('[data-testid="confirm-remove-service"]').trigger('click')
    await flushPromises()

    const dialog = wrapper.get('dialog.confirmation-dialog')
    expect(dialog.attributes('open')).toBeDefined()
    expect(dialog.get('[role="alert"]').text()).toContain('Removal is temporarily unavailable')
    expect(routerPush).not.toHaveBeenCalled()
  })
})
