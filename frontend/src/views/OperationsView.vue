<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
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
  const actions = Object.entries(recovery)
    .filter(([code]) => row.reasons.includes(code) &&
      (code !== 'VECTOR_FAILED' || row.embeddingCoverage.enabled))
    .map(([, key]) => t(key, { action: t('details.retryEmbeddings') }))
  if (row.headStatus === 'UNKNOWN') actions.push(t('operations.checkProvider'))
  if (row.headStatus === 'DRIFTED') actions.push(t('operations.checkSync'))
  if (row.projectionStatus === 'FAILED') actions.push(t('operations.projectionFailure'))
  return actions
}

const attentionOnly = ref(false)
const services = computed(() => (page.value?.items ?? []).map(row => {
  const actions = recommendations(row)
  return { row, actions, needsAttention: actions.length > 0 || row.projectionStatus === 'REINDEX_REQUIRED' }
}))
const issues = computed(() => services.value.filter(item => item.needsAttention))
const visible = computed(() => attentionOnly.value ? issues.value : services.value)
</script>

<template>
  <section class="page-section operations" aria-labelledby="operations-title">
    <header class="health-heading">
      <div>
        <h1 id="operations-title">{{ t('operations.title') }}</h1>
        <p v-if="page">{{ t('operations.asOf') }}
          <time :datetime="page.asOf" :title="page.asOf">{{ formatDateTime(page.asOf) }}</time>
        </p>
      </div>
      <button type="button" class="button button--secondary" data-test="refresh" :aria-label="t('common.refresh')" :title="t('common.refresh')" @click="load(offset)">
        <svg width="17" height="17" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
          <path d="M17 3v5h-5M17 8a7 7 0 1 0 0 4"/>
        </svg>
        <span>{{ t('common.refresh') }}</span>
      </button>
    </header>
    <p v-if="failed" role="alert" class="error-banner">{{ t(page ? 'operations.stale' : 'operations.error') }}</p>
    <p v-if="exhausted" role="status" class="inline-notice">{{ t('discovery.exhausted') }}</p>
    <template v-if="page">
      <div class="toolbar">
        <span v-if="page.items.length && (offset || page.hasMore)" class="scope">{{ t('operations.onPage') }}</span>
        <div v-if="page.items.length" class="filters" role="group" :aria-label="t('operations.onPage')">
          <button data-test="all" :aria-pressed="!attentionOnly" @click="attentionOnly = false">
            {{ t('operations.all') }} <span>{{ services.length }}</span>
          </button>
          <button data-test="attention" :aria-pressed="attentionOnly" @click="attentionOnly = true">
            {{ t('operations.attention') }} <span>{{ issues.length }}</span>
          </button>
        </div>
        <div v-if="offset || page.hasMore" class="paging">
          <button type="button" class="button button--ghost" data-test="previous" :disabled="!offset" @click="load(offset - limit)">
            {{ t('discovery.back') }}
          </button>
          <span>{{ t('operations.page', { value: offset / limit + 1 }) }}</span>
          <button type="button" class="button button--ghost" data-test="next" :disabled="!page.hasMore" @click="load(offset + limit)">
            {{ t('discovery.next') }}
          </button>
        </div>
      </div>
      <p v-if="!page.items.length" role="status" class="empty-panel">{{ t('operations.empty') }}</p>
      <p v-else-if="!visible.length" role="status" class="empty-panel">{{ t('operations.noIssues') }}</p>
      <div v-else class="health-list">
        <div class="columns headings" aria-hidden="true">
          <span>{{ t('operations.service') }}</span>
          <span>{{ t('operations.published') }}</span>
          <span>{{ t('operations.attempt') }}</span>
          <span>{{ t('operations.architecture') }}</span>
        </div>
        <article v-for="{ row, actions, needsAttention } in visible" :key="row.serviceId"
          class="columns service" :class="{ attention: needsAttention }">
          <div>
            <h2><RouterLink :to="`/services/${row.serviceId}`">{{ row.serviceName }}</RouterLink></h2>
            <span :class="{ warning: row.headStatus === 'UNKNOWN' || row.headStatus === 'DRIFTED' }">{{ t(`operations.${row.headStatus}`) }}</span>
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
            <span :class="{ warning: row.projectionStatus === 'FAILED' || row.projectionStatus === 'REINDEX_REQUIRED' }">
              {{ t(projectionAvailabilityMessageKey(row.projectionStatus) ?? 'operations.ready') }}
            </span>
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
          </div>
          <ul v-if="actions.length" class="guidance">
            <li v-for="action in actions" :key="action">{{ action }}</li>
          </ul>
        </article>
      </div>
    </template>
    <p v-else-if="!failed" class="loading-panel" role="status">{{ t('operations.loading') }}</p>
  </section>
</template>

<style scoped>
.operations { padding-top: 2rem; }
.health-heading, .toolbar, .filters, .paging, .filters button {
  display: flex; align-items: center; gap: .7rem;
}
.health-heading, .toolbar { justify-content: space-between; flex-wrap: wrap; margin-bottom: 1.1rem; }
.health-heading h1 {
  margin: 0; font: 400 clamp(2rem, 3.3vw, 2.75rem)/1.06 var(--font-serif); letter-spacing: -.024em;
}
.health-heading p { margin: .45rem 0 0; color: var(--text-muted); font-size: .87rem; }
.health-heading .button { text-transform: none; letter-spacing: normal; }
.scope { color: var(--text-muted); font-size: .85rem; }
.filters {
  margin-right: auto;
  padding: .22rem; gap: .2rem; background: var(--panel-soft);
  border: 1px solid var(--line); border-radius: var(--radius-lg);
}
.filters button {
  justify-content: center; gap: .5rem; border: 0; border-radius: var(--radius);
  padding: .45rem .75rem; background: transparent; color: var(--text-soft);
  cursor: pointer; font: 600 .85rem var(--font-sans); transition: background var(--transition), color var(--transition);
}
.filters button:hover { background: var(--panel); }
.filters button[aria-pressed=true] { background: var(--accent); color: var(--accent-ink); }
.filters span {
  font: 600 .76rem var(--font-mono); border-radius: var(--radius-pill); padding: .15rem .42rem;
  background: color-mix(in srgb, currentColor 12%, transparent);
}
.paging { font-size: .86rem; color: var(--text-muted); }
.paging button { padding-inline: .6rem; }
.health-list { border: 1px solid var(--line); border-radius: var(--radius-lg); background: var(--panel); box-shadow: var(--shadow-raised); }
.columns {
  display: grid; grid-template-columns: 1.4fr 1fr 1.05fr 2fr; gap: .7rem 1.2rem;
  padding: .95rem 1.15rem; overflow-wrap: anywhere;
}
.headings {
  padding-block: .7rem; font-size: .83rem; font-weight: 600; color: var(--text-muted);
  background: var(--panel-soft); border-radius: var(--radius-lg) var(--radius-lg) 0 0;
}
.service { border-top: 1px solid var(--line); color: var(--text-soft); font-size: .86rem; line-height: 1.45; }
.service:last-child { border-radius: 0 0 var(--radius-lg) var(--radius-lg); }
.service.attention { box-shadow: inset 3px 0 var(--warning-border); }
.service > div { display: flex; flex-direction: column; align-items: flex-start; gap: .25rem; min-width: 0; }
.service h2 { margin: 0; font: 600 1rem/1.35 var(--font-sans); }
.service a { color: var(--accent-strong); text-decoration: none; }
.service a:hover { text-decoration: underline; text-underline-offset: .18em; }
.service :deep(.status-badge) { max-width: 100%; white-space: normal; letter-spacing: normal; }
.service code { font: .86rem/1.5 var(--font-mono); color: var(--text); }
.warning { color: var(--warning-text); }
.guidance {
  grid-column: 1 / -1; margin: 0; padding: .5rem .8rem .5rem 1.8rem;
  color: var(--warning-text); background: var(--warning-bg); border-radius: var(--radius);
}
.guidance li + li { margin-top: .2rem; }
@media (min-width: 851px) {
  .service strong { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
}
@media (max-width: 850px) {
  .operations { padding-top: 1.25rem; }
  .health-list { display: grid; gap: .85rem; background: transparent; border: 0; box-shadow: none; }
  .headings { display: none; }
  .service, .service:last-child {
    grid-template-columns: repeat(2, minmax(0, 1fr)); gap: .8rem;
    padding: .95rem; background: var(--panel); border: 1px solid var(--line); border-radius: var(--radius-lg);
  }
  .service > div:first-child, .service > div:last-of-type { grid-column: 1 / -1; }
  .service > div:last-of-type { padding-top: .7rem; border-top: 1px solid var(--line); }
  .service strong { color: var(--text-muted); font-size: .8rem; }
  .health-heading, .toolbar { margin-bottom: .85rem; }
}
@media (max-width: 560px) {
  .health-heading > div { display: contents; }
  .health-heading h1 { width: 100%; font-size: clamp(1.55rem, 8vw, 2rem); }
  .health-heading p { margin: 0; font-size: .8rem; }
  .health-heading .button { padding-inline: .65rem; font-size: .8rem; }
  .filters, .paging { width: 100%; justify-content: space-between; }
  .filters button { flex: 1 0 auto; padding: .55rem .35rem; font-size: .82rem; }
  .paging { gap: .25rem; }
}
@media (max-width: 390px) {
  .health-heading .button span { display: none; }
  .health-heading .button { width: 2.5rem; height: 2.5rem; padding: 0; }
}
</style>
