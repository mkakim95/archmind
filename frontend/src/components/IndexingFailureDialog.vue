<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { listIndexingJobs } from '@/api/indexing'
import type { CatalogService, IndexingJob } from '@/api/types'
import StatusBadge from '@/components/StatusBadge.vue'
import { useI18n } from '@/i18n'
import {
  failureCode,
  failureDetail,
  failureHint,
  failureReason,
  formatDateTime,
  formatDuration,
  hasFileFailures,
  isFailureStatus,
  shortSha,
} from '@/lib/format'

const props = defineProps<{
  service: CatalogService
  jobId?: string | null
  /**
   * Jobs the opening page already holds. Showing them straight away spares the round trip that
   * used to leave the dialog spinning over data the page had loaded seconds earlier; refreshing
   * still reads from the server.
   */
  knownJobs?: IndexingJob[] | null
}>()

const emit = defineEmits<{ (event: 'close'): void }>()

const { t } = useI18n()
const dialog = ref<HTMLDialogElement | null>(null)
const jobs = ref<IndexingJob[]>(props.knownJobs ?? [])
const loading = ref(!props.knownJobs?.length)
const loadError = ref('')
const copied = ref(false)

const failedJob = computed(() => {
  if (props.jobId) {
    const requested = jobs.value.find((job) => job.id === props.jobId)
    if (requested) return requested
  }
  return (
    jobs.value.find((job) => isFailureStatus(job.status)) ??
    jobs.value.find((job) => job.failureSummary) ??
    jobs.value.find((job) => hasFileFailures(job)) ??
    null
  )
})

/**
 * A job that finished successfully while losing files has nothing to explain itself with: no
 * failure status, no summary, no exception. Only its counter says what happened, so the reason
 * is written from that instead of read off a summary that was never recorded.
 */
const partialLoss = computed(
  () =>
    Boolean(failedJob.value) &&
    !isFailureStatus(failedJob.value?.status) &&
    hasFileFailures(failedJob.value),
)

const exceptionText = computed(() => failedJob.value?.failureDetail ?? '')

onMounted(() => {
  dialog.value?.showModal()
  if (!jobs.value.length) void load()
})

async function load() {
  loading.value = true
  loadError.value = ''
  copied.value = false
  try {
    jobs.value = await listIndexingJobs(props.service.id, 20)
  } catch (error) {
    loadError.value =
      error instanceof Error && error.message ? error.message : t('failure.loadError')
  } finally {
    loading.value = false
  }
}

async function copyDetail(detail: string) {
  try {
    await navigator.clipboard?.writeText(detail)
    copied.value = true
  } catch {
    // A blocked clipboard leaves the text on screen to select by hand.
    copied.value = false
  }
}

function close() {
  if (dialog.value?.open) {
    dialog.value.close()
    return
  }
  emit('close')
}
</script>

<template>
  <dialog
    ref="dialog"
    class="failure-dialog"
    :aria-label="t('failure.dialogAria')"
    @cancel.prevent="close"
    @close="emit('close')"
    @click.self="close"
  >
    <article class="failure-panel">
      <header class="failure-panel__header">
        <div>
          <p class="eyebrow">{{ partialLoss ? t('failure.partialTitle') : t('failure.title') }}</p>
          <h2>{{ t('failure.subtitle', { name: service.name, branch: service.indexedBranch }) }}</h2>
        </div>
        <StatusBadge :status="failedJob?.status ?? service.lastIndexingStatus" />
      </header>

      <div v-if="loading" class="loading-panel" role="status">
        <span class="large-spinner" aria-hidden="true"></span>
        {{ t('failure.loading') }}
      </div>

      <p v-else-if="loadError" class="inline-notice inline-notice--error" role="alert">
        {{ loadError }}
      </p>

      <p v-else-if="!failedJob" class="inline-notice" role="status">{{ t('failure.noFailures') }}</p>

      <template v-else>
        <section v-if="partialLoss" class="failure-reason failure-reason--partial" role="status">
          <p class="failure-reason__text">
            {{
              t('failure.partialReason', {
                failed: failedJob.failedFiles,
                total: failedJob.totalFiles,
              })
            }}
          </p>
          <p class="failure-reason__hint">{{ t('failure.partialHint') }}</p>
        </section>

        <section v-else class="failure-reason" role="alert">
          <p class="failure-reason__text">{{ failureReason(failedJob.failureSummary) }}</p>
          <p class="failure-reason__hint">{{ failureHint(failedJob.failureSummary) }}</p>
          <p class="failure-reason__code">
            <span>{{ t('failure.codeTitle') }}</span>
            <code>{{ failureCode(failedJob.failureSummary) || '—' }}</code>
            <template v-if="failureDetail(failedJob.failureSummary)">
              <span>{{ t('failure.exceptionTitle') }}</span>
              <code>{{ failureDetail(failedJob.failureSummary) }}</code>
            </template>
          </p>
        </section>

        <section v-if="!partialLoss" class="failure-trace" aria-labelledby="failure-trace-title">
          <div class="failure-trace__header">
            <h3 id="failure-trace-title">{{ t('failure.detailTitle') }}</h3>
            <button
              v-if="exceptionText"
              class="text-button"
              type="button"
              @click="copyDetail(exceptionText)"
            >
              {{ copied ? t('failure.copied') : t('failure.copy') }}
            </button>
          </div>
          <pre v-if="exceptionText" class="failure-trace__text">{{ exceptionText }}</pre>
          <p v-else class="failure-trace__missing">{{ t('failure.detailMissing') }}</p>
          <p v-if="exceptionText" class="failure-trace__note">{{ t('failure.detailRedacted') }}</p>
        </section>

        <dl class="failure-facts">
          <div>
            <dt>{{ t('failure.jobId') }}</dt>
            <dd><code>{{ failedJob.id }}</code></dd>
          </div>
          <div>
            <dt>{{ t('failure.jobType') }}</dt>
            <dd>
              {{
                failedJob.type === 'FULL'
                  ? t('details.fullIndex')
                  : t('details.incrementalIndex')
              }}
              ·
              {{
                failedJob.trigger === 'MANUAL' ? t('details.manual') : t('details.providerPush')
              }}
            </dd>
          </div>
          <div>
            <dt>{{ t('failure.branch') }}</dt>
            <dd><code>{{ failedJob.branch }}</code></dd>
          </div>
          <div>
            <dt>{{ t('failure.targetCommit') }}</dt>
            <dd :title="failedJob.targetCommit"><code>{{ shortSha(failedJob.targetCommit) }}</code></dd>
          </div>
          <div>
            <dt>{{ t('failure.attempts') }}</dt>
            <dd>{{ failedJob.attemptCount }}</dd>
          </div>
          <div>
            <dt>{{ t('failure.duration') }}</dt>
            <dd>{{ formatDuration(failedJob.durationMillis) }}</dd>
          </div>
          <div>
            <dt>{{ t('failure.acceptedAt') }}</dt>
            <dd>{{ formatDateTime(failedJob.acceptedAt) }}</dd>
          </div>
          <div>
            <dt>{{ t('failure.startedAt') }}</dt>
            <dd>{{ formatDateTime(failedJob.startedAt) }}</dd>
          </div>
          <div>
            <dt>{{ t('failure.finishedAt') }}</dt>
            <dd>{{ formatDateTime(failedJob.finishedAt) }}</dd>
          </div>
          <div v-if="failedJob.status === 'RETRYABLE'">
            <dt>{{ t('failure.retryAt') }}</dt>
            <dd>{{ formatDateTime(failedJob.availableAt) }}</dd>
          </div>
          <div class="failure-facts__wide">
            <dt>{{ t('failure.files') }}</dt>
            <dd>
              {{
                t('failure.filesValue', {
                  total: failedJob.totalFiles,
                  processed: failedJob.processedFiles,
                  skipped: failedJob.skippedFiles,
                  deleted: failedJob.deletedFiles,
                  failed: failedJob.failedFiles,
                  excluded: failedJob.excludedFiles,
                })
              }}
            </dd>
          </div>
        </dl>

        <section class="failure-log" aria-labelledby="failure-log-title">
          <h3 id="failure-log-title">{{ t('failure.historyTitle') }}</h3>
          <ol>
            <li v-for="job in jobs" :key="job.id" :class="{ 'is-current': job.id === failedJob.id }">
              <span class="failure-log__time">{{ formatDateTime(job.finishedAt ?? job.acceptedAt) }}</span>
              <StatusBadge :status="job.status" />
              <code>{{ shortSha(job.targetCommit) }}</code>
              <span class="failure-log__summary">{{ job.failureSummary ?? '—' }}</span>
            </li>
          </ol>
          <p class="failure-log__note">{{ t('failure.serverLogsHint', { id: failedJob.id }) }}</p>
        </section>
      </template>

      <footer class="failure-panel__footer">
        <button class="text-button" type="button" :disabled="loading" @click="load">
          {{ t('common.refresh') }}
        </button>
        <button class="button button--secondary" type="button" @click="close">
          {{ t('failure.close') }}
        </button>
      </footer>
    </article>
  </dialog>
</template>
