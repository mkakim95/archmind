import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { generateDiagram } from '@/api/diagram'
import { deleteService, getService, listServices } from '@/api/catalog'
import {
  cancelIndexingJob,
  getIndexingJob,
  getServiceStatus,
  listIndexingJobs,
  requestReindex,
  retryEmbeddings,
} from '@/api/indexing'
import type { VerifiedDiagram } from '@/api/types'
import { POLL_INTERVAL_MS } from '@/composables/useBoundedPoll'
import ServiceDetailsView from '@/views/ServiceDetailsView.vue'
import { catalogService, deferred, indexingJob, sourceEvidence } from './fixtures'

let params: { id: string }
const routerPush = vi.hoisted(() => vi.fn())

vi.mock('vue-router', () => ({
  RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
  useRoute: () => ({ params }),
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
  retryEmbeddings: vi.fn(),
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

const pending = { enabled: true, eligible: 3, ready: 1, pending: 2, failed: 0 }
const ready = { ...pending, ready: 3, pending: 0 }

function semanticStatus(embeddingCoverage = ready, serviceId = 'orders') {
  const { active, automaticIndexingAvailable, language, framework, frameworkVersion, buildTool,
    lastIndexedCommit, lastIndexingStatus, updatedAt } = catalogService()
  return { serviceId, embeddingCoverage, active, automaticIndexingAvailable, language, framework,
    frameworkVersion, buildTool, lastIndexedCommit, lastIndexingStatus, updatedAt }
}

function mountPublishedService() {
  const service = catalogService()
  vi.mocked(getService).mockResolvedValue(service)
  vi.mocked(listServices).mockResolvedValue([service])
  vi.mocked(listIndexingJobs).mockResolvedValue([indexingJob()])
  vi.mocked(generateDiagram).mockResolvedValue(null)
  return mount(ServiceDetailsView, { global })
}

describe('ServiceDetailsView', () => {
  beforeEach(() => {
    params = reactive({ id: 'orders' })
    vi.mocked(getServiceStatus).mockReset().mockResolvedValue(semanticStatus())
    routerPush.mockReset()
    vi.mocked(deleteService).mockReset()
    vi.mocked(requestReindex).mockResolvedValue({ requestId: 'job-new', accepted: true })
  })

  it('shows disabled semantic search with dormant work independently of a completed publication', async () => {
    vi.useFakeTimers()
    try {
      vi.mocked(getServiceStatus).mockResolvedValue(semanticStatus({ ...pending, enabled: false }))
      const wrapper = mountPublishedService()
      await flushPromises()
      expect(wrapper.text()).toContain('Semantic search disabled')
      expect(wrapper.text()).not.toContain('Indexing failed')
      expect(wrapper.text()).toContain('2 pending')
      expect(wrapper.text()).toContain('Completed')
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 2)
      expect(getServiceStatus).toHaveBeenCalledOnce()
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('retries failed vectors for the selected service and follows pending work after indexing ends', async () => {
    vi.useFakeTimers()
    try {
      vi.mocked(getServiceStatus)
        .mockResolvedValueOnce(semanticStatus({ ...pending, failed: 2, pending: 0 }))
        .mockResolvedValueOnce(semanticStatus(pending))
      vi.mocked(retryEmbeddings).mockResolvedValue({ requeued: 2 })
      const wrapper = mountPublishedService()
      await flushPromises()
      expect(wrapper.text()).toContain('Semantic search incomplete')
      expect(wrapper.text()).toContain('1 of 3')
      expect(wrapper.text()).toContain('2 failed')
      expect(wrapper.text()).toContain('Completed')
      expect(wrapper.text()).not.toContain('Indexing failed')
      await wrapper.get('[data-testid="retry-embeddings"]').trigger('click')
      await flushPromises()
      expect(retryEmbeddings).toHaveBeenCalledWith('orders')
      expect(wrapper.text()).toContain('Semantic search catching up')
      expect(wrapper.get('button.button--accent').attributes('disabled')).toBeUndefined()
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 3)
      expect(wrapper.text()).toContain('Semantic search ready')
      expect(wrapper.text()).toContain('3 of 3')
      expect(getServiceStatus).toHaveBeenCalledTimes(3)
      expect(getIndexingJob).not.toHaveBeenCalled()
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('refreshes the whole publication once when a semantic tick discovers a new commit', async () => {
    vi.useFakeTimers()
    try {
      const second = catalogService({ lastIndexedCommit: 'bbbbbbbbbbbbbbbb', language: 'Kotlin' })
      const jobs = deferred<ReturnType<typeof indexingJob>[]>()
      const facts = deferred<VerifiedDiagram | null>()
      vi.mocked(getServiceStatus).mockResolvedValueOnce(semanticStatus(pending))
        .mockResolvedValue({ ...semanticStatus(pending), lastIndexedCommit: second.lastIndexedCommit })
      vi.mocked(generateDiagram).mockResolvedValueOnce(architectureDiagram())
      const wrapper = mountPublishedService()
      await flushPromises()
      expect(wrapper.text()).toContain('GET/orders/{id}')
      vi.mocked(getService).mockResolvedValue(second)
      vi.mocked(listIndexingJobs).mockReturnValue(jobs.promise)
      vi.mocked(generateDiagram).mockReturnValue(facts.promise)
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
      // While B's history is in flight, the commit must still agree with A's facts.
      expect(wrapper.text()).toContain('0123456789')
      expect(wrapper.text()).not.toContain('bbbbbbbbbb')
      jobs.resolve([indexingJob({ id: 'next', type: 'INCREMENTAL', targetCommit: second.lastIndexedCommit! })])
      await flushPromises()
      expect(wrapper.text()).toContain('bbbbbbbbbb')
      expect(wrapper.text()).toContain('Kotlin')
      expect(wrapper.get('.job-list').text()).toContain('Incremental')
      expect(wrapper.text()).not.toContain('GET/orders/{id}')
      const next = architectureDiagram()
      next.nodes.find(node => node.id === 'api-node')!.label = 'GET /resources'
      facts.resolve(next)
      await flushPromises()
      expect(wrapper.text()).toContain('GET/resources')
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 3)
      expect(getService).toHaveBeenCalledTimes(2)
      expect(listIndexingJobs).toHaveBeenCalledTimes(2)
      expect(generateDiagram).toHaveBeenCalledTimes(2)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('starts following an external job and ignores a late diagram from the previous publication', async () => {
    vi.useFakeTimers()
    try {
      const previous = deferred<VerifiedDiagram | null>()
      vi.mocked(generateDiagram).mockReturnValueOnce(previous.promise)
      vi.mocked(getServiceStatus).mockResolvedValueOnce(semanticStatus(pending))
        .mockResolvedValue({ ...semanticStatus({ ...ready, ready: 0, eligible: 0 }), latestAttemptStatus: 'RUNNING', latestAttemptCommit: 'bbbbbbbb' })
      const wrapper = mountPublishedService()
      await flushPromises()
      const active = indexingJob({ id: 'external', targetCommit: 'bbbbbbbb', status: 'RUNNING', finishedAt: null })
      vi.mocked(getService).mockResolvedValue(catalogService())
      vi.mocked(listIndexingJobs).mockResolvedValue([active])
      vi.mocked(getIndexingJob).mockResolvedValue(active)
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 3)
      previous.resolve(architectureDiagram())
      await flushPromises()
      expect(wrapper.text()).not.toContain('GET/orders/{id}')
      expect(wrapper.get('.current-job .status-badge').text()).toContain('Indexing')
      expect(wrapper.get('.detail-metrics .status-badge').text()).toBe('Ready')
      expect(wrapper.get('.current-job').text()).toContain('bbbbbbb')
      expect(getIndexingJob).toHaveBeenCalledWith('orders', 'external')
      expect(getServiceStatus).toHaveBeenCalledTimes(2)
      expect(getService).toHaveBeenCalledTimes(2)
      expect(listIndexingJobs).toHaveBeenCalledTimes(2)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('drops a late publication refresh after navigation, including any job it would start', async () => {
    vi.useFakeTimers()
    try {
      const late = deferred<ReturnType<typeof indexingJob>[]>()
      vi.mocked(getServiceStatus).mockResolvedValueOnce(semanticStatus(pending))
        .mockResolvedValueOnce({ ...semanticStatus(), lastIndexingStatus: 'RUNNING' })
        .mockResolvedValue(semanticStatus(ready, 'other'))
      const wrapper = mountPublishedService()
      await flushPromises()
      vi.mocked(getService).mockResolvedValueOnce(catalogService({ lastIndexingStatus: 'RUNNING' }))
        .mockResolvedValue(catalogService({ id: 'other', name: 'Other' }))
      vi.mocked(listIndexingJobs).mockReturnValueOnce(late.promise).mockResolvedValue([])
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
      expect(listIndexingJobs).toHaveBeenCalledTimes(2)
      params.id = 'other'
      await flushPromises()
      late.resolve([indexingJob({ status: 'RUNNING', finishedAt: null })])
      await flushPromises()
      expect(wrapper.text()).toContain('Other')
      expect(wrapper.text()).toContain('Semantic search ready')
      expect(getIndexingJob).not.toHaveBeenCalled()
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('keeps the terminal job if refreshed history still contains its running state', async () => {
    const active = indexingJob({ status: 'RUNNING', finishedAt: null })
    const service = catalogService({ lastIndexingStatus: 'RUNNING' })
    vi.mocked(getService).mockResolvedValueOnce(service).mockResolvedValue(catalogService())
    vi.mocked(listServices).mockResolvedValue([service])
    vi.mocked(listIndexingJobs).mockResolvedValueOnce([active]).mockResolvedValue([active])
    vi.mocked(getIndexingJob).mockResolvedValueOnce(indexingJob()).mockReturnValue(deferred<never>().promise)
    vi.mocked(generateDiagram).mockResolvedValue(null)
    const wrapper = mount(ServiceDetailsView, { global })
    await flushPromises()
    expect(wrapper.get('.current-job .status-badge').text()).toContain('Completed')
    expect(getIndexingJob).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('does not restart semantic polling if the retry completes after leaving the page', async () => {
    const late = deferred<{ requeued: number }>()
    vi.mocked(retryEmbeddings).mockReturnValueOnce(late.promise)
    vi.mocked(getServiceStatus).mockResolvedValueOnce(semanticStatus({ ...pending, failed: 2, pending: 0 }))
    const wrapper = mountPublishedService()
    await flushPromises()
    await wrapper.get('[data-testid="retry-embeddings"]').trigger('click')
    wrapper.unmount()
    late.resolve({ requeued: 2 })
    await flushPromises()
    expect(getServiceStatus).toHaveBeenCalledOnce()
  })

  it('does not count missing vectors or empty publications as ready', async () => {
    vi.mocked(getServiceStatus).mockResolvedValueOnce(semanticStatus({ ...ready, ready: 1 }))
      .mockResolvedValueOnce(semanticStatus({ ...ready, eligible: 0, ready: 0 }))
    const incomplete = mountPublishedService()
    await flushPromises()
    expect(incomplete.text()).toContain('Semantic search incomplete')
    expect(incomplete.find('[data-testid="retry-embeddings"]').exists()).toBe(false)
    incomplete.unmount()
    const empty = mountPublishedService()
    await flushPromises()
    expect(empty.text()).toContain('No eligible chunks')
    expect(empty.text()).not.toContain('Semantic search ready')
    empty.unmount()
  })

  it('ignores a late semantic status when switching services', async () => {
    const late = deferred<ReturnType<typeof semanticStatus>>()
    vi.mocked(getServiceStatus).mockReturnValueOnce(late.promise)
      .mockResolvedValueOnce(semanticStatus(ready, 'other'))
    const wrapper = mountPublishedService()
    await flushPromises()
    vi.mocked(getService).mockResolvedValue(catalogService({ id: 'other', name: 'Other' }))
    params.id = 'other'
    await flushPromises()
    late.resolve(semanticStatus({ ...pending, enabled: false }))
    await flushPromises()
    expect(wrapper.text()).toContain('Other')
    expect(wrapper.text()).toContain('Semantic search ready')
    expect(wrapper.text()).not.toContain('Semantic search disabled')
    wrapper.unmount()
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
    vi.mocked(getServiceStatus).mockResolvedValue({
      ...semanticStatus({ ...ready, ready: 0, eligible: 0 }),
      language: null, framework: null, frameworkVersion: null, buildTool: null,
      lastIndexedCommit: null, lastIndexingStatus: 'NOT_INDEXED',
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
      embeddingCoverage: ready,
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

  it('reads disabled coverage when opening a running job, without duplicating each job poll', async () => {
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
      embeddingCoverage: { enabled: false, eligible: 0, ready: 0, pending: 0, failed: 0 },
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
      const wrapper = mount(ServiceDetailsView, { global })
      await flushPromises()
      expect(wrapper.text()).toContain('Semantic search disabled')
      expect(wrapper.text()).toContain('Indexing')
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 3)
      await flushPromises()

      // The polled job is already a live status. Asking for the service row beside every tick
      // doubled the traffic of a page that is watched for the whole length of a run.
      expect(vi.mocked(getIndexingJob).mock.calls.length).toBeGreaterThan(1)
      expect(getServiceStatus).toHaveBeenCalledOnce()
      expect(getService).toHaveBeenCalledOnce()
      expect(listIndexingJobs).toHaveBeenCalledOnce()
      wrapper.unmount()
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
      embeddingCoverage: ready,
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
