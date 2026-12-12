<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { deleteService, getService, listServices } from '@/api/catalog'
import {
  cancelIndexingJob,
  getIndexingJob,
  getServiceStatus,
  listIndexingJobs,
  requestReindex,
  retryEmbeddings,
} from '@/api/indexing'
import type {
  CatalogService,
  EmbeddingCoverage,
  IndexingJob,
  ProjectionAvailability,
  ServiceIndexingStatus,
  VerifiedDiagram,
} from '@/api/types'
import ArchitectureSummaryCard from '@/components/ArchitectureSummaryCard.vue'
import type { SummaryPreview } from '@/components/ArchitectureSummaryCard.vue'
import DetectedProperties from '@/components/DetectedProperties.vue'
import IndexingFailureDialog from '@/components/IndexingFailureDialog.vue'
import IndexingProgressBar from '@/components/IndexingProgressBar.vue'
import OdometerNumber from '@/components/OdometerNumber.vue'
import StatusBadge from '@/components/StatusBadge.vue'
import { loadArchitectureFacts } from '@/composables/architectureFacts'
import { useBoundedPoll } from '@/composables/useBoundedPoll'
import { useI18n } from '@/i18n'
import { summarizeArchitecture, TABLE_ACCESS_MESSAGE_KEYS } from '@/lib/architecture'
import {
  ACTIVE_JOB_STATUSES,
  completedFiles,
  describeIndexingProgress,
  isCancellableJob,
} from '@/lib/indexingProgress'
import { projectionAvailabilityMessageKey } from '@/lib/projectionAvailability'
import {
  formatDateTime,
  hasFileFailures,
  isFailureStatus,
  providerLabel,
  shortSha,
} from '@/lib/format'

const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const fromOperations = window.history.state?.back === '/operations'

function returnToList(event: MouseEvent) {
  if ((!fromOperations && window.history.state?.back !== '/services') || event.button !== 0 ||
      event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
  event.preventDefault()
  router.back()
}
const serviceId = computed(() => String(route.params.id ?? ''))
const service = ref<CatalogService | null>(null)
const allServices = ref<CatalogService[]>([])
const jobs = ref<IndexingJob[]>([])
const factsDiagram = ref<VerifiedDiagram | null>(null)
/** What the cross-service dependency query could see; only the dependency section depends on it. */
const dependencyProjectionAvailability = ref<ProjectionAvailability | null>(null)
const loading = ref(true)
const pageError = ref('')
const architectureLoading = ref(false)
const architectureError = ref('')
const architectureNotice = ref('')
const architectureIncomplete = ref(false)
const reindexing = ref(false)
const coverage = ref<EmbeddingCoverage | null>(null)
const coverageError = ref('')
const retryingEmbeddings = ref(false)
const actionError = ref('')
const notice = ref('')
const pollJobId = ref('')
const pollingError = ref('')
const failureOpen = ref(false)
const failureJobId = ref<string | null>(null)
const removeDialog = ref<HTMLDialogElement | null>(null)
const removing = ref(false)
const removeError = ref('')
const cancelDialog = ref<HTMLDialogElement | null>(null)
const cancelling = ref(false)
let loadGeneration = 0
/** The job status the last poll reported, so a refresh is spent only on an actual transition. */
let lastPolledStatus = ''

const latestJob = computed(() => jobs.value[0] ?? null)
const hasIndexedCommit = computed(() => Boolean(service.value?.lastIndexedCommit?.trim()))
const cancellable = computed(() => isCancellableJob(latestJob.value))
const inContextPass = computed(
  () => describeIndexingProgress(latestJob.value)?.phase === 'CONTEXT',
)
/** The file counters as a share of the run, kept for the breakdown line under the bar. */
const fileProgressPercent = computed(() => {
  const job = latestJob.value
  if (!job || job.totalFiles <= 0) return 0
  return Math.min(100, Math.round((completedFiles(job) / job.totalFiles) * 100))
})
const architecture = computed(() =>
  summarizeArchitecture(factsDiagram.value, serviceId.value, allServices.value),
)

/**
 * Whether the job details are worth opening. A failed status is the obvious case; a job that
 * finished while losing individual files is the quiet one, and its counter is the only place that
 * outcome shows up.
 */
function detailsOpenable(
  status: string | null | undefined,
  job: IndexingJob | null,
): boolean {
  return isFailureStatus(status) || hasFileFailures(job)
}

function detailsHint(status: string | null | undefined): string {
  return isFailureStatus(status) ? t('failure.badgeHint') : t('failure.partialBadgeHint')
}
const PREVIEW_LIMIT = 4
const apiPreview = computed<SummaryPreview[]>(() =>
  architecture.value.endpoints.slice(0, PREVIEW_LIMIT).map((endpoint) => ({
    id: endpoint.id,
    badge: endpoint.method || t('architecture.unknownMethod'),
    label: endpoint.path,
  })),
)
const tablePreview = computed<SummaryPreview[]>(() =>
  architecture.value.tables.slice(0, PREVIEW_LIMIT).map((table) => ({
    id: table.id,
    badge: t(TABLE_ACCESS_MESSAGE_KEYS[table.access]),
    label: table.qualifiedName,
  })),
)
const eventPreview = computed<SummaryPreview[]>(() =>
  architecture.value.events.slice(0, PREVIEW_LIMIT).map((event) => ({
    id: event.id,
    badge: event.direction === 'PRODUCES'
      ? t('architecture.produces')
      : t('architecture.consumes'),
    label: event.topic,
  })),
)
const dependencyPreview = computed<SummaryPreview[]>(() =>
  architecture.value.dependencies.slice(0, PREVIEW_LIMIT).map((dependency) => ({
    id: dependency.id,
    badge: t('architecture.calls'),
    label: dependency.target,
  })),
)
const dependencyUnavailableMessage = computed(() => {
  const key = projectionAvailabilityMessageKey(dependencyProjectionAvailability.value)
  return key ? t(key) : ''
})
const serviceProjectionMessage = computed(() => {
  const key = projectionAvailabilityMessageKey(service.value?.architectureProjectionStatus)
  return key ? t(key) : ''
})

const semanticStatus = computed(() => {
  const value = coverage.value
  if (!value) return ''
  if (!value.enabled) return t('details.semanticDisabled')
  if (!value.eligible) return t('details.semanticEmpty')
  if (value.failed || value.ready + value.pending < value.eligible) return t('details.semanticIncomplete')
  return value.pending ? t('details.semanticPending') : t('details.semanticReady')
})

const semanticCounts = computed(() => {
  if (!coverage.value?.eligible) return ''
  const { ready, eligible, pending, failed } = coverage.value
  return t('details.semanticCounts', { ready, eligible, pending, failed })
})

function samePublication(current: CatalogService, status: ServiceIndexingStatus) {
  return current.lastIndexedCommit === status.lastIndexedCommit
    && current.lastIndexingStatus === status.lastIndexingStatus
    && current.active === status.active
    && current.architectureProjectionStatus === status.architectureProjectionStatus
    && current.architectureProjectionCommit === status.architectureProjectionCommit
}

async function readSnapshot(requestedId: string) {
  const [updatedService, recentJobs] = await Promise.all([
    getService(requestedId),
    listIndexingJobs(requestedId, 20),
  ])
  return { updatedService, recentJobs }
}

function applySnapshot({ updatedService, recentJobs }: Awaited<ReturnType<typeof readSnapshot>>) {
  service.value = updatedService
  jobs.value = recentJobs
  factsDiagram.value = null
  dependencyProjectionAvailability.value = null
  beginPollingLatestActiveJob()
  void loadArchitecture()
}

async function readSemanticStatus() {
  const requestedId = serviceId.value
  const generation = loadGeneration
  const status = await getServiceStatus(requestedId)
  // A different operator or webhook may have published or started a run during catch-up.
  // Fetch the matching history before replacing any metadata shown with the old facts.
  const changed = isCurrentLoad(generation, requestedId) && service.value
    && !poller.running.value && (!samePublication(service.value, status)
      || (status.latestAttemptStatus && (status.latestAttemptStatus !== latestJob.value?.status
        || status.latestAttemptCommit !== latestJob.value?.targetCommit)))
  const snapshot = changed ? await readSnapshot(requestedId) : null
  return { status, snapshot }
}

// A source job can finish long before the last vector. This poll never blocks reindexing.
const statusPoller = useBoundedPoll(
  readSemanticStatus,
  {
    shouldContinue: ({ status, snapshot }) =>
      (status.embeddingCoverage.enabled && status.embeddingCoverage.pending > 0)
      || Boolean(snapshot && !samePublication(snapshot.updatedService, status)),
    onValue: ({ status, snapshot }) => {
      if (status.serviceId !== serviceId.value || !service.value) return
      coverageError.value = ''
      if (snapshot && !poller.running.value) applySnapshot(snapshot)
      coverage.value = snapshot && !samePublication(snapshot.updatedService, status)
        ? null
        : status.embeddingCoverage
    },
    onError: () => {
      coverageError.value = t('details.semanticError')
    },
  },
)

const poller = useBoundedPoll(
  () => getIndexingJob(serviceId.value, pollJobId.value),
  {
    shouldContinue: (job) => ACTIVE_JOB_STATUSES.has(job.status),
    onValue: (job) => {
      pollingError.value = ''
      upsertJob(job)
      // The job response is already a live status; the service row only changes when the run
      // moves between states, which is the one moment worth a second request.
      const changed = job.status !== lastPolledStatus
      lastPolledStatus = job.status
      if (!ACTIVE_JOB_STATUSES.has(job.status)) {
        void refreshAfterTerminalStatus(job)
      } else if (changed) {
        statusPoller.start()
      }
    },
    onError: (error) => {
      pollingError.value = errorMessage(error, t('details.liveStatusError'))
    },
  },
)

onMounted(() => void load())
onBeforeUnmount(() => {
  ++loadGeneration
})
watch(serviceId, () => void load())

async function load() {
  const requestedId = serviceId.value
  const generation = ++loadGeneration
  poller.stop()
  statusPoller.stop()
  statusPoller.reset()
  coverage.value = null
  coverageError.value = ''
  retryingEmbeddings.value = false
  loading.value = true
  pageError.value = ''
  actionError.value = ''
  notice.value = ''
  pollingError.value = ''
  reindexing.value = false
  architectureLoading.value = false
  architectureError.value = ''
  factsDiagram.value = null
  dependencyProjectionAvailability.value = null
  architectureNotice.value = ''
  architectureIncomplete.value = false
  try {
    const [snapshot, catalog] = await Promise.all([readSnapshot(requestedId), listServices()])
    if (!isCurrentLoad(generation, requestedId)) return
    allServices.value = catalog
    applySnapshot(snapshot)
    statusPoller.start()
  } catch (error) {
    if (!isCurrentLoad(generation, requestedId)) return
    pageError.value = errorMessage(error, t('details.loadError'))
  } finally {
    if (isCurrentLoad(generation, requestedId)) loading.value = false
  }
}

async function loadArchitecture() {
  const generation = loadGeneration
  const targetService = service.value
  const requestedId = serviceId.value
  if (!targetService || targetService.id !== requestedId) return
  const current = () => isCurrentLoad(generation, requestedId) && service.value === targetService
  if (!targetService.active) {
    architectureLoading.value = false
    architectureError.value = t('details.activateForArchitecture')
    return
  }
  architectureLoading.value = true
  architectureError.value = ''
  architectureNotice.value = ''
  architectureIncomplete.value = false
  dependencyProjectionAvailability.value = null
  try {
    const facts = await loadArchitectureFacts(targetService, allServices.value)
    if (!current()) return
    factsDiagram.value = facts.diagram
    dependencyProjectionAvailability.value = facts.projectionAvailability
    architectureNotice.value = facts.notice
    architectureError.value = facts.error
    architectureIncomplete.value = facts.incomplete
  } catch (error) {
    if (!current()) return
    architectureError.value = errorMessage(
      error,
      t('details.factsLoadError'),
    )
    architectureIncomplete.value = true
  } finally {
    if (current()) architectureLoading.value = false
  }
}

async function requestFullReindex() {
  if (!service.value) return
  const isInitialIndex = !hasIndexedCommit.value
  const requestedId = service.value.id
  const generation = loadGeneration
  reindexing.value = true
  actionError.value = ''
  notice.value = ''
  try {
    const receipt = await requestReindex(requestedId)
    if (!isCurrentLoad(generation, requestedId) || service.value?.id !== requestedId) return
    notice.value = receipt.accepted
      ? t(isInitialIndex ? 'details.indexAccepted' : 'details.reindexAccepted')
      : t(isInitialIndex ? 'details.indexAlreadyQueued' : 'details.reindexAlreadyQueued')
    pollJobId.value = receipt.requestId
    if (receipt.accepted) {
      upsertJob(acceptedJob(receipt.requestId, requestedId, service.value.indexedBranch))
    }
    lastPolledStatus = ''
    poller.start()
  } catch (error) {
    if (!isCurrentLoad(generation, requestedId)) return
    actionError.value = errorMessage(
      error,
      t(isInitialIndex ? 'details.indexRequestError' : 'details.reindexRequestError'),
    )
  } finally {
    if (isCurrentLoad(generation, requestedId)) reindexing.value = false
  }
}

function openRemoveConfirmation() {
  removeError.value = ''
  removeDialog.value?.showModal()
}

function closeRemoveConfirmation() {
  if (!removing.value) {
    removeDialog.value?.close()
  }
}

async function removeCurrentService() {
  if (!service.value) return
  const requestedId = service.value.id
  const generation = loadGeneration
  const resumePolling = poller.running.value
  removing.value = true
  removeError.value = ''
  poller.stop()
  statusPoller.stop()
  try {
    await deleteService(requestedId)
    if (!isCurrentLoad(generation, requestedId)) return
    ++loadGeneration
    removeDialog.value?.close()
    await router.push('/services')
  } catch (error) {
    if (!isCurrentLoad(generation, requestedId)) return
    removeError.value = errorMessage(error, t('details.removeError'))
    if (resumePolling) poller.start()
    else statusPoller.start()
  } finally {
    if (generation === loadGeneration) removing.value = false
  }
}

function beginPollingLatestActiveJob() {
  const active = jobs.value.find((job) => ACTIVE_JOB_STATUSES.has(job.status))
  if (!active) return
  pollJobId.value = active.id
  lastPolledStatus = active.status
  poller.start()
}

function openCancelConfirmation() {
  actionError.value = ''
  cancelDialog.value?.showModal()
}

function closeCancelConfirmation() {
  if (!cancelling.value) cancelDialog.value?.close()
}

/**
 * Asks the run to stop.
 *
 * <p>A queued job stops at once; a running one is only asked to, and keeps reporting itself as
 * running until it reaches its next file. Polling therefore continues either way — the job's own
 * status is what says when it is really over.
 */
async function cancelCurrentRun() {
  const job = latestJob.value
  if (!job || !service.value) return
  const requestedId = service.value.id
  const generation = loadGeneration
  cancelling.value = true
  actionError.value = ''
  notice.value = ''
  try {
    const outcome = await cancelIndexingJob(requestedId, job.id)
    if (!isCurrentLoad(generation, requestedId)) return
    notice.value = t(
      outcome.outcome === 'CANCELLED'
        ? 'details.cancelAccepted'
        : outcome.outcome === 'CANCELLATION_REQUESTED'
          ? 'details.cancelRequested'
          : 'details.cancelAlreadyFinished',
    )
    cancelDialog.value?.close()
    if (outcome.outcome === 'CANCELLATION_REQUESTED') {
      pollJobId.value = job.id
      if (!poller.running.value) poller.start()
    } else {
      poller.stop()
      await refreshAfterTerminalStatus({ ...job, status: outcome.status })
    }
  } catch (error) {
    if (!isCurrentLoad(generation, requestedId)) return
    actionError.value = errorMessage(error, t('details.cancelError'))
  } finally {
    if (isCurrentLoad(generation, requestedId)) cancelling.value = false
  }
}

async function retryFailedEmbeddings() {
  const requestedId = serviceId.value
  const generation = loadGeneration
  retryingEmbeddings.value = true
  actionError.value = ''
  notice.value = ''
  try {
    const { requeued } = await retryEmbeddings(requestedId)
    if (!isCurrentLoad(generation, requestedId)) return
    notice.value = t('details.requeuedEmbeddings', { count: requeued })
    statusPoller.start()
  } catch {
    if (isCurrentLoad(generation, requestedId)) actionError.value = t('details.retryEmbeddingsError')
  } finally {
    if (isCurrentLoad(generation, requestedId)) retryingEmbeddings.value = false
  }
}

async function refreshAfterTerminalStatus(terminal: IndexingJob) {
  const requestedId = serviceId.value
  const generation = loadGeneration
  statusPoller.stop()
  coverage.value = null
  try {
    const snapshot = await readSnapshot(requestedId)
    if (!isCurrentLoad(generation, requestedId)) return
    // A lagging history must not restart the run we just saw finish. Reopened jobs
    // reuse the ID but carry a new acceptance time.
    snapshot.recentJobs = snapshot.recentJobs.map(job =>
      job.id === terminal.id && job.acceptedAt === terminal.acceptedAt && ACTIVE_JOB_STATUSES.has(job.status)
        ? terminal
        : job,
    )
    applySnapshot(snapshot)
  } catch {
    // Keep the terminal job already returned by the polling endpoint visible.
  } finally {
    if (isCurrentLoad(generation, requestedId)) statusPoller.start()
  }
}

function openFailure(jobId: string | null) {
  failureJobId.value = jobId
  failureOpen.value = true
}

function closeFailure() {
  failureOpen.value = false
  failureJobId.value = null
}

/**
 * The job the server has just accepted, as the page can already describe it.
 *
 * <p>It stands in until the first poll answers, so the run appears the moment it is requested
 * rather than a cadence later. Every counter is zero because nothing has happened yet.
 */
function acceptedJob(jobId: string, serviceIdentifier: string, branch: string): IndexingJob {
  const acceptedAt = new Date().toISOString()
  return {
    id: jobId,
    serviceId: serviceIdentifier,
    branch,
    targetCommit: '',
    type: 'FULL',
    trigger: 'MANUAL',
    status: 'ACCEPTED',
    attemptCount: 0,
    totalFiles: 0,
    processedFiles: 0,
    skippedFiles: 0,
    deletedFiles: 0,
    failedFiles: 0,
    excludedFiles: 0,
    contextTotalFiles: 0,
    contextReadFiles: 0,
    acceptedAt,
    startedAt: null,
    finishedAt: null,
    claimAt: null,
    heartbeatAt: null,
    availableAt: acceptedAt,
    durationMillis: null,
    cancellationRequested: false,
    failureSummary: null,
    failureDetail: null,
  }
}

function upsertJob(job: IndexingJob) {
  if (job.serviceId !== serviceId.value) return
  const index = jobs.value.findIndex((item) => item.id === job.id)
  if (index === -1) jobs.value.unshift(job)
  else jobs.value.splice(index, 1, job)
}

function isCurrentLoad(generation: number, requestedId: string): boolean {
  return generation === loadGeneration && requestedId === serviceId.value
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}
</script>

<template>
  <section class="page-section detail-page" aria-labelledby="service-detail-title">
    <RouterLink v-if="fromOperations" class="back-link" to="/operations" @click.capture="returnToList">
      <span aria-hidden="true">←</span>
      {{ t('operations.nav') }}
    </RouterLink>
    <RouterLink v-else class="back-link" to="/services" @click.capture="returnToList">
      <span aria-hidden="true">←</span>
      {{ t('details.backToCatalog') }}
    </RouterLink>

    <div v-if="loading" class="loading-panel" role="status">
      <span class="large-spinner" aria-hidden="true"></span>
      {{ t('details.loading') }}
    </div>

    <div v-else-if="pageError" class="empty-panel empty-panel--error" role="alert">
      <span class="empty-panel__icon" aria-hidden="true">!</span>
      <h1 id="service-detail-title">{{ t('details.unavailable') }}</h1>
      <p>{{ pageError }}</p>
      <button class="button button--secondary" type="button" @click="load">
        {{ t('common.tryAgain') }}
      </button>
    </div>

    <template v-else-if="service">
      <header class="detail-hero">
        <div class="detail-hero__identity">
          <div class="service-monogram service-monogram--large" aria-hidden="true">
            {{ service.name.slice(0, 2).toUpperCase() }}
          </div>
          <div>
            <div class="detail-hero__titleline">
              <h1 id="service-detail-title">{{ service.name }}</h1>
              <span v-if="!service.active" class="inactive-pill">{{ t('details.inactive') }}</span>
            </div>
            <p>{{ service.repositoryUrl }}</p>
            <div class="detail-tags">
              <span>{{ t('details.branch', { branch: service.indexedBranch }) }}</span>
              <span v-if="serviceProjectionMessage" role="status">
                {{ serviceProjectionMessage }}
              </span>
            </div>
            <DetectedProperties class="detected-properties--hero" :source="service" />
          </div>
        </div>
        <div class="detail-hero__actions">
          <button
            class="button button--accent"
            type="button"
            :disabled="!service.active || reindexing || poller.running.value || removing"
            @click="requestFullReindex"
          >
            <span v-if="reindexing" class="button-spinner" aria-hidden="true"></span>
            {{
              reindexing
                ? t('details.requesting')
                : poller.running.value
                  ? t('details.indexingInProgress')
                  : t(hasIndexedCommit ? 'details.runFullReindex' : 'details.runFullIndex')
            }}
          </button>
          <button
            class="button button--danger"
            data-testid="remove-service"
            type="button"
            :disabled="removing"
            @click="openRemoveConfirmation"
          >
            {{ t('details.removeService') }}
          </button>
        </div>
      </header>

      <p v-if="notice" class="success-banner" role="status">{{ notice }}</p>
      <p v-if="actionError" class="error-banner" role="alert">{{ actionError }}</p>

      <div class="detail-metrics">
        <article>
          <span>{{ t('details.indexingStatus') }}</span>
          <StatusBadge :status="service.lastIndexingStatus" />
        </article>
        <article>
          <span>{{ t('details.lastIndexedCommit') }}</span>
          <strong :title="service.lastIndexedCommit ?? undefined"><code>{{ shortSha(service.lastIndexedCommit) }}</code></strong>
        </article>
        <article>
          <span>{{ t('details.sourceProject') }}</span>
          <strong>{{ providerLabel(service.provider) }} · #{{ service.providerProjectId }}</strong>
        </article>
        <article>
          <span>{{ t('services.group') }}</span>
          <strong :title="service.groupPath ?? undefined">{{ service.groupPath ?? t('services.ungrouped') }}</strong>
        </article>
        <article>
          <span>{{ t('details.lastUpdate') }}</span>
          <strong>{{ formatDateTime(service.updatedAt) }}</strong>
        </article>
      </div>

      <section v-if="coverage" class="section-heading section-heading--compact" aria-live="polite">
        <div>
          <h2>{{ semanticStatus }}</h2>
          <p v-if="semanticCounts">{{ semanticCounts }}</p>
        </div>
        <button
          v-if="service.active && coverage.enabled && coverage.failed > 0"
          class="text-button"
          data-testid="retry-embeddings"
          type="button"
          :disabled="retryingEmbeddings || removing"
          @click="retryFailedEmbeddings"
        >
          {{ t('details.retryEmbeddings') }}
        </button>
      </section>
      <p v-if="coverageError || statusPoller.exhausted.value" class="inline-notice" role="status">
        {{ coverageError || t('details.semanticStopped') }}
        <button class="text-button" type="button" @click="statusPoller.start">
          {{ t('common.refresh') }}
        </button>
      </p>

      <section
        v-if="latestJob"
        class="current-job"
        aria-labelledby="current-job-title"
        aria-live="polite"
      >
        <div class="current-job__header">
          <div>
            <p class="eyebrow">
              {{ t('details.currentJob') }} · <code :title="latestJob.targetCommit">{{ shortSha(latestJob.targetCommit) }}</code>
            </p>
            <h2 id="current-job-title">
              {{
                latestJob.type === 'FULL'
                  ? t('details.fullRepositoryIndex')
                  : t('details.incrementalIndex')
              }}
            </h2>
          </div>
          <StatusBadge
            :status="latestJob.status"
            :interactive="detailsOpenable(latestJob.status, latestJob)"
            :hint="detailsHint(latestJob.status)"
            @select="openFailure(latestJob.id)"
          />
        </div>
        <IndexingProgressBar :job="latestJob" />
        <div class="job-progress-copy">
          <!-- During the repository-wide pass no file counter has moved, and printing zeros
               beside a bar that is filling is what made a working run look stuck. -->
          <span v-if="latestJob.totalFiles && !inContextPass">
            {{
              t(
                latestJob.failedFiles ? 'details.progressWithFailures' : 'details.progress',
                {
                  progress: fileProgressPercent,
                  processed: latestJob.processedFiles,
                  skipped: latestJob.skippedFiles,
                  deleted: latestJob.deletedFiles,
                  failed: latestJob.failedFiles,
                },
              )
            }}
          </span>
          <span v-else-if="!latestJob.totalFiles">{{ t('details.waitingDiscovery') }}</span>
          <span>{{ t('details.attempt', { count: latestJob.attemptCount }) }}</span>
        </div>
        <p v-if="latestJob.excludedFiles" class="job-excluded" role="status">
          {{ t('details.excludedFiles', { excluded: latestJob.excludedFiles }) }}
        </p>
        <p
          v-if="latestJob.failedFiles && !isFailureStatus(latestJob.status)"
          class="job-partial"
          role="status"
        >
          {{ t('details.partialFailure', { failed: latestJob.failedFiles }) }}
        </p>
        <p v-if="cancellable || latestJob.cancellationRequested" class="current-job__actions">
          <button
            class="button button--ghost"
            data-testid="cancel-indexing"
            type="button"
            :disabled="!cancellable || cancelling"
            @click="openCancelConfirmation"
          >
            <span v-if="cancelling" class="button-spinner" aria-hidden="true"></span>
            {{
              cancelling || latestJob.cancellationRequested
                ? t('details.cancelling')
                : t('details.cancelRun')
            }}
          </button>
        </p>
        <p v-if="poller.paused.value" class="inline-notice" role="status">
          {{ t('details.pollingPaused') }}
        </p>
        <p v-if="poller.exhausted.value" class="inline-notice" role="status">
          {{ t('details.pollingStopped') }}
          <button class="text-button" type="button" @click="load">
            {{ t('common.refresh') }}
          </button>
        </p>
        <p v-if="latestJob.failureSummary" class="job-failure" role="alert">{{ latestJob.failureSummary }}</p>
        <p v-if="pollingError" class="inline-notice inline-notice--error" role="alert">{{ pollingError }}</p>
      </section>

      <div class="section-heading">
        <div>
          <h2>{{ t('details.detectedArchitecture') }}</h2>
          <p>{{ t('details.architectureDescription') }}</p>
        </div>
        <button class="text-button" type="button" :disabled="architectureLoading" @click="loadArchitecture()">
          {{ t('details.refreshFacts') }}
        </button>
      </div>

      <p v-if="architectureError" class="inline-notice inline-notice--error" role="alert">
        {{ architectureError }}
      </p>
      <p v-if="architectureNotice" class="inline-notice" role="status">
        {{ architectureNotice }}
      </p>

      <div class="architecture-grid">
        <ArchitectureSummaryCard
          icon="API"
          :title="t('details.apisTitle')"
          :description="t('details.apisDescription')"
          :count="architecture.endpoints.length"
          :preview="apiPreview"
          :to="`/services/${serviceId}/apis`"
          :loading="architectureLoading"
          :incomplete="architectureIncomplete"
        />
        <ArchitectureSummaryCard
          icon="DB"
          :title="t('details.databaseTitle')"
          :description="t('details.databaseDescription')"
          :count="architecture.tables.length"
          :preview="tablePreview"
          :to="`/services/${serviceId}/tables`"
          :loading="architectureLoading"
          :incomplete="architectureIncomplete"
        />
        <ArchitectureSummaryCard
          icon="K"
          :title="t('details.kafkaTitle')"
          :description="t('details.kafkaDescription')"
          :count="architecture.events.length"
          :preview="eventPreview"
          :to="`/services/${serviceId}/events`"
          :loading="architectureLoading"
          :incomplete="architectureIncomplete"
        />
        <ArchitectureSummaryCard
          icon="↗"
          :title="t('details.dependenciesTitle')"
          :description="t('details.dependenciesDescription')"
          :count="architecture.dependencies.length"
          :preview="dependencyPreview"
          :to="`/services/${serviceId}/dependencies`"
          :loading="architectureLoading"
          :incomplete="architectureIncomplete"
          :unavailable-message="dependencyUnavailableMessage"
        />
      </div>

      <section class="job-history" aria-labelledby="job-history-title">
        <div class="section-heading section-heading--compact">
          <h2 id="job-history-title">{{ t('details.recentJobs') }}</h2>
          <span class="count-pill"><OdometerNumber :value="jobs.length" /></span>
        </div>

        <div v-if="!jobs.length" class="job-history__empty">{{ t('details.noJobs') }}</div>
        <ol v-else class="job-list">
          <li v-for="job in jobs" :key="job.id">
            <div>
              <strong>
                {{ job.type === 'FULL' ? t('details.fullIndex') : t('details.incrementalIndex') }}
              </strong>
              <span>
                {{ job.trigger === 'MANUAL' ? t('details.manual') : t('details.providerPush') }}
                · {{ formatDateTime(job.acceptedAt) }}
              </span>
            </div>
            <code :title="job.targetCommit">{{ shortSha(job.targetCommit) }}</code>
            <span :class="{ 'job-list__files--failed': job.failedFiles }">
              {{
                t(job.failedFiles ? 'details.filesWithFailures' : 'details.files', {
                  processed: job.processedFiles,
                  total: job.totalFiles,
                  failed: job.failedFiles,
                })
              }}
            </span>
            <StatusBadge
              :status="job.status"
              :interactive="detailsOpenable(job.status, job)"
              :hint="detailsHint(job.status)"
              @select="openFailure(job.id)"
            />
          </li>
        </ol>
      </section>
    </template>
  </section>

  <IndexingFailureDialog
    v-if="failureOpen && service"
    :service="service"
    :job-id="failureJobId"
    :known-jobs="jobs"
    @close="closeFailure"
  />

  <dialog
    v-if="service && latestJob"
    ref="cancelDialog"
    class="confirmation-dialog"
    aria-labelledby="cancel-indexing-title"
    aria-describedby="cancel-indexing-description"
    @cancel.prevent="closeCancelConfirmation"
  >
    <section class="confirmation-panel">
      <p class="eyebrow">
              {{ t('details.currentJob') }} · <code :title="latestJob.targetCommit">{{ shortSha(latestJob.targetCommit) }}</code>
            </p>
      <h2 id="cancel-indexing-title">
        {{ t('details.cancelTitle', { name: service.name }) }}
      </h2>
      <p id="cancel-indexing-description" class="confirmation-panel__description">
        {{ t('details.cancelDescription') }}
      </p>
      <div class="confirmation-panel__actions">
        <button
          class="button button--secondary"
          type="button"
          :disabled="cancelling"
          @click="closeCancelConfirmation"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          class="button button--danger"
          data-testid="confirm-cancel-indexing"
          type="button"
          :disabled="cancelling"
          @click="cancelCurrentRun"
        >
          <span v-if="cancelling" class="button-spinner" aria-hidden="true"></span>
          {{ cancelling ? t('details.cancelling') : t('details.confirmCancel') }}
        </button>
      </div>
    </section>
  </dialog>

  <dialog
    v-if="service"
    ref="removeDialog"
    class="confirmation-dialog"
    aria-labelledby="remove-service-title"
    aria-describedby="remove-service-description"
    @cancel.prevent="closeRemoveConfirmation"
    @close="removeError = ''"
  >
    <section class="confirmation-panel">
      <p class="eyebrow">{{ t('details.removeService') }}</p>
      <h2 id="remove-service-title">
        {{ t('details.removeTitle', { name: service.name }) }}
      </h2>
      <p id="remove-service-description" class="confirmation-panel__description">
        {{ t('details.removeDescription') }}
      </p>
      <p v-if="removeError" class="error-banner" role="alert">{{ removeError }}</p>
      <div class="confirmation-panel__actions">
        <button
          class="button button--secondary"
          type="button"
          :disabled="removing"
          @click="closeRemoveConfirmation"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          class="button button--danger"
          data-testid="confirm-remove-service"
          type="button"
          :disabled="removing"
          @click="removeCurrentService"
        >
          <span v-if="removing" class="button-spinner" aria-hidden="true"></span>
          {{ removing ? t('details.removing') : t('details.confirmRemove') }}
        </button>
      </div>
    </section>
  </dialog>
</template>
