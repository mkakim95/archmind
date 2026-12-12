<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { getOperations, type OperationsPage, type ServiceOperations } from '@/api/operations'
import StatusBadge from '@/components/StatusBadge.vue'
import { useBoundedPoll } from '@/composables/useBoundedPoll'
import { useI18n, type MessageKey } from '@/i18n'
import { formatDateTime, shortSha } from '@/lib/format'
import { projectionAvailabilityMessageKey } from '@/lib/projectionAvailability'

const { t } = useI18n()
const limit = 50
const page = ref<OperationsPage>()
const savedOffset = window.history.state?.operationsOffset
const offset = ref<number>(Number.isSafeInteger(savedOffset) && savedOffset >= 0 &&
  savedOffset <= 2147483647 && savedOffset % limit === 0 ? savedOffset : 0)
const failed = ref(false)
let requested = offset.value

const { start, exhausted } = useBoundedPoll(() => getOperations(requested, limit), {
  shouldContinue: () => true,
  onValue(value) {
    page.value = value
    if (offset.value !== requested) {
      offset.value = requested
      window.history.replaceState({ ...window.history.state, operationsOffset: requested }, '')
    }
    failed.value = false
  },
  onError() {
    // Keep the last successful page and its navigation together.
    requested = offset.value
    failed.value = true
  },
})

function load(target: number) {
  requested = target
  start()
}

onMounted(start)

const recovery = {
  ATTEMPT_FAILED: 'operations.reviewFailure',
  LEASE_EXPIRED: 'operations.waitForReclaim',
  BLOCKED_PREDECESSOR: 'operations.blocked',
  VECTOR_FAILED: 'operations.retryVectors',
} as const satisfies Record<string, MessageKey>

function recommendations(row: ServiceOperations) {
  return Object.entries(recovery)
    .filter(([code]) => row.reasons.includes(code) &&
      (code !== 'VECTOR_FAILED' || row.embeddingCoverage.enabled))
    .map(([, key]) => t(key, { action: t('details.retryEmbeddings') }))
}
</script>

<template>
  <section class="page-section" aria-labelledby="operations-title">
    <header class="page-heading">
      <div>
        <h1 id="operations-title">{{ t('operations.title') }}</h1>
        <p v-if="page">{{ t('operations.asOf') }}
          <time :datetime="page.asOf" :title="page.asOf">{{ formatDateTime(page.asOf) }}</time>
        </p>
      </div>
      <button type="button" class="button button--secondary" data-test="refresh" @click="load(offset)">
        {{ t('common.refresh') }}
      </button>
    </header>
    <p v-if="failed" role="alert" class="error-banner">{{ t(page ? 'operations.stale' : 'operations.error') }}</p>
    <p v-if="exhausted" role="status" class="inline-notice">{{ t('discovery.exhausted') }}</p>
    <template v-if="page">
      <div class="paging">
        <button type="button" class="button button--ghost" data-test="previous" :disabled="!offset" @click="load(offset - limit)">
          {{ t('discovery.back') }}
        </button>
        <span>{{ t('operations.page', { value: offset / limit + 1 }) }}</span>
        <button type="button" class="button button--ghost" data-test="next" :disabled="!page.hasMore" @click="load(offset + limit)">
          {{ t('discovery.next') }}
        </button>
      </div>
      <p v-if="!page.items.length" role="status" class="empty-panel">{{ t('operations.empty') }}</p>
      <article v-for="row in page.items" :key="row.serviceId" class="service">
        <div>
          <h2><RouterLink :to="`/services/${row.serviceId}`">{{ row.serviceName }}</RouterLink></h2>
          <span>{{ t(`operations.${row.headStatus}`) }}</span>
        </div>
        <div data-test="published">
          <strong>{{ t('operations.published') }}</strong>
          <code :title="row.publishedSha ?? undefined">{{ shortSha(row.publishedSha) }}</code>
          <span v-if="row.publicationGeneration != null">{{ t('operations.generation', { value: row.publicationGeneration }) }}</span>
        </div>
        <div data-test="attempt">
          <strong>{{ t('operations.attempt') }}</strong>
          <code v-if="row.latestAttemptCommit" :title="row.latestAttemptCommit">{{ shortSha(row.latestAttemptCommit) }}</code>
          <StatusBadge v-if="row.latestAttemptStatus" :status="row.latestAttemptStatus" />
          <span v-else>{{ t('operations.none') }}</span>
        </div>
        <div>
          <span>{{ t(projectionAvailabilityMessageKey(row.projectionStatus) ?? 'projection.ready') }}</span>
          <template v-if="row.embeddingCoverage.enabled">
            <span>{{ t('operations.coverage', {
              ready: row.embeddingCoverage.ready, eligible: row.embeddingCoverage.eligible,
              failed: row.embeddingCoverage.failed, pending: row.embeddingCoverage.pending,
            }) }}</span>
            <span v-if="row.reasons.includes('VECTOR_PENDING')">{{ t('details.semanticIncomplete') }}</span>
          </template>
          <span v-else>{{ t('operations.disabled') }}</span>
          <span v-if="row.oldestWaitingAt">{{ t('operations.waiting', { date: formatDateTime(row.oldestWaitingAt) }) }}</span>
          <span v-if="row.nextRetryAt">{{ t('operations.retry', { date: formatDateTime(row.nextRetryAt) }) }}</span>
          <span v-if="row.lastHeartbeatAt">{{ t('operations.heartbeat', { date: formatDateTime(row.lastHeartbeatAt) }) }}</span>
          <strong v-if="row.projectionStatus === 'FAILED'">{{ t('operations.projectionFailure') }}</strong>
          <strong v-for="action in recommendations(row)" :key="action">{{ action }}</strong>
        </div>
      </article>
    </template>
    <p v-else-if="!failed" class="loading-panel" role="status">{{ t('operations.loading') }}</p>
  </section>
</template>

<style scoped>
.paging { display: flex; justify-content: center; align-items: center; gap: 1rem; margin-bottom: 1rem; }
.service {
  display: grid;
  grid-template-columns: 1.3fr 1fr 1fr 2.2fr;
  gap: 1rem;
  border-top: 1px solid var(--line);
  padding: 1.25rem 0;
  color: var(--text-soft);
  font-size: .9rem;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.service > div { display: flex; flex-direction: column; align-items: flex-start; gap: .35rem; }
.service h2 { margin: 0; font-size: 1rem; }
.service a { color: var(--accent-strong); text-decoration: underline; }
.service code { font-family: var(--font-mono); }
.service > div:last-child strong { color: var(--warning-text); }
@media (max-width: 800px) {
  .service { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .service > div:first-child, .service > div:last-child { grid-column: 1 / -1; }
}
</style>
