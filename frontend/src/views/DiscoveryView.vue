<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import * as api from '@/api/discovery'
import { listServiceGroups } from '@/api/groups'
import { ApiClientError } from '@/api/http'
import type {
  DiscoveryDraft, DiscoveryEntry, DiscoveryScan, DiscoverySubscription,
  ImportReceipt, ImportSummary, ServiceGroup,
} from '@/api/types'
import { session } from '@/auth/session'
import { useBoundedPoll } from '@/composables/useBoundedPoll'
import { t } from '@/i18n'
import { formatDateTime, providerLabel, statusLabel } from '@/lib/format'

const denied = ref(false)
const isAdmin = computed(() => session.value?.authenticated && session.value.discoveryAdmin && !denied.value)
const submitting = ref(false)
const error = ref('')
const groups = ref<ServiceGroup[]>([])
const sources = ref<DiscoverySubscription[]>([])
const draft = ref<DiscoveryDraft>({
  provider: 'GITEA', namespace: '', targetGroupId: null, intervalHours: 6, enabled: true,
})
const scan = ref<DiscoveryScan>()
const source = computed(() => sources.value.find(item => item.id === scan.value?.subscriptionId))
const offset = ref(0)
const recent = ref<ImportSummary[]>([])
const receipt = ref<ImportReceipt>()
const selected = ref(new Map<string, { entry: DiscoveryEntry, name: string }>())
const maxBatch = 1000
const editable = computed(() => isAdmin.value && source.value?.enabled && scan.value?.importable
  && scan.value.state === 'COMPLETE' && !submitting.value)
const conflicts = computed(() => {
  const seen = new Set<string>()
  return [...selected.value.values()].filter(({ entry, name }) => {
    const original = defaultName(entry).toLowerCase()
    const approved = name.trim().toLowerCase() || original
    if ((entry.decision === 'NAME_CONFLICT' && approved === original) || seen.has(approved)) return true
    seen.add(approved)
    return false
  })
})
const canImport = computed(() => isAdmin.value && scan.value?.state === 'COMPLETE'
  && !submitting.value && selected.value.size > 0 && conflicts.value.length === 0
  && editable.value && selected.value.size <= maxBatch)

function defaultName(entry: DiscoveryEntry) {
  return entry.fullName.split('/').at(-1) ?? entry.fullName
}

function eligible(entry: DiscoveryEntry) {
  return editable.value && typeof entry.projectId === 'string' && /^[1-9]\d*$/.test(entry.projectId)
    && (entry.decision === 'NEW' || entry.decision === 'NAME_CONFLICT')
    && !entry.archived && !entry.empty && !entry.fork && entry.defaultBranch
    && (selected.value.has(entry.projectId) || selected.value.size < maxBatch)
}

function toggle(entry: DiscoveryEntry) {
  if (!eligible(entry)) return
  if (!selected.value.delete(entry.projectId)) selected.value.set(entry.projectId, { entry, name: '' })
}

function report(reason: unknown) {
  if (reason instanceof ApiClientError && [401, 403].includes(reason.status)) denied.value = true
  error.value = reason instanceof ApiClientError ? reason.message : t('discovery.error')
}

async function run(action: () => Promise<void>) {
  if (submitting.value || !isAdmin.value) return
  submitting.value = true
  error.value = ''
  try {
    await action()
  } catch (reason) {
    report(reason)
  } finally {
    submitting.value = false
  }
}

function active(state: string | null) {
  return state === 'QUEUED' || state === 'RUNNING' || state === 'RETRYABLE'
}

const scanPoll = useBoundedPoll(() => api.preview(scan.value!.id, offset.value), {
  shouldContinue: page => active(page.state),
  onValue: page => {
    scan.value = page
    if (source.value?.latestScanId === page.id) {
      source.value.latestState = page.state
      source.value.failureCode = page.failureCode
      if (page.state === 'COMPLETE') source.value.lastCompleteScanId = page.id
    }
  },
  onError: report,
})
const receiptPoll = useBoundedPoll(() => api.receipt(receipt.value!.id), {
  shouldContinue: processing,
  onValue: result => { receipt.value = result },
  onError: report,
})

watch(isAdmin, allowed => {
  if (!allowed) {
    scanPoll.stop()
    receiptPoll.stop()
    selected.value.clear()
  }
})

function processing(result: ImportReceipt) {
  return result.items.some(item => item.state === 'PENDING' || item.state === 'REGISTERED'
    || item.state === 'QUEUED' && ['ACCEPTED', 'PENDING', 'RUNNING', 'EMBEDDING_PENDING', 'RETRYABLE']
      .includes(item.jobStatus ?? ''))
}

async function showReceipt(id: string) {
  receiptPoll.stop()
  receipt.value = await api.receipt(id)
  if (isAdmin.value && processing(receipt.value)) receiptPoll.start()
}

async function showScan(id: string | null, start = 0) {
  scanPoll.stop()
  if (id !== scan.value?.id) {
    selected.value.clear()
    scan.value = undefined
  }
  if (!id) return
  const page = await api.preview(id, start)
  scan.value = page
  offset.value = start
  if (!page.importable) selected.value.clear()
  if (isAdmin.value && active(page.state)) scanPoll.start()
}

async function refresh() {
  const [subscriptions, catalogGroups, imports] = await Promise.all([
    api.subscriptions(), listServiceGroups(), api.recentImports(),
  ])
  sources.value = subscriptions
  groups.value = catalogGroups
  recent.value = imports
  await showScan(source.value?.latestScanId ?? subscriptions.find(item => item.latestScanId)?.latestScanId ?? null)
  if (receipt.value && isAdmin.value) await showReceipt(receipt.value.id)
}

async function subscribe() {
  await api.subscribe(draft.value)
  draft.value.namespace = ''
  sources.value = await api.subscriptions()
}

async function changeEnabled(item: DiscoverySubscription) {
  await api.setEnabled(item.id, !item.enabled)
  item.enabled = !item.enabled
  if (source.value?.id === item.id) await showScan(null)
  sources.value = await api.subscriptions()
}

async function start(item: DiscoverySubscription) {
  const { id } = await api.startScan(item.id)
  await showScan(null)
  sources.value = await api.subscriptions()
  if (isAdmin.value) await showScan(id)
}

// A request may have committed before its response was lost. Keep its key until
// the server acknowledges it or the operator submits different approved names.
let pending: { signature: string, key: string } | undefined
async function submit() {
  if (!canImport.value || !scan.value) return
  const scanId = scan.value.id
  const names = Object.fromEntries([...selected.value].map(([id, value]) => [id, value.name.trim()]))
  const signature = JSON.stringify([scanId, names])
  if (pending?.signature !== signature) {
    const key = Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-')
    pending = { signature, key }
  }
  const { key } = pending
  await run(async () => {
    let accepted
    try {
      accepted = await api.submit(scanId, names, key)
    } catch (reason) {
      if (reason instanceof ApiClientError && reason.status === 409 && scan.value) scan.value.importable = false
      throw reason
    }
    pending = undefined
    selected.value.clear()
    recent.value = [{ id: accepted.id, scanId }, ...recent.value.filter(item => item.id !== accepted.id)].slice(0, 20)
    if (isAdmin.value) await showReceipt(accepted.id)
  })
}

async function retry() {
  if (!receipt.value) return
  const { id } = await api.retry(receipt.value.id)
  if (isAdmin.value) await showReceipt(id)
}

function reasons(entry: DiscoveryEntry) {
  return [...new Set([entry.decision, ...entry.reasons])].map(code => {
    switch (code) {
      case 'URL_CHANGED': case 'NAME_CHANGED': case 'BRANCH_CHANGED': return t(`discovery.${code}`)
      default: return code === entry.decision ? t(`discovery.${entry.decision}`) : code
    }
  }).join(' · ')
}

onMounted(() => run(refresh))
</script>

<template>
  <section class="page-section discovery" aria-labelledby="discovery-title">
    <div class="page-heading">
      <div>
        <RouterLink class="text-button" to="/services">← {{ t('services.title') }}</RouterLink>
        <h1 id="discovery-title">{{ t('discovery.title') }}</h1>
        <p class="page-intro">{{ t('discovery.intro') }}</p>
      </div>
      <button v-if="isAdmin" class="button button--ghost" :disabled="submitting" @click="run(refresh)">
        {{ t('common.refresh') }}
      </button>
    </div>
    <p v-if="!isAdmin" class="error-banner" role="alert">{{ t('discovery.denied') }}</p>
    <template v-else>
      <p v-if="error" class="error-banner" role="alert">{{ error }}</p>
      <p v-if="scanPoll.exhausted.value || receiptPoll.exhausted.value" role="status">{{ t('discovery.exhausted') }}</p>
      <section>
        <h2>{{ t('discovery.sources') }}</h2>
        <form class="controls" @submit.prevent="run(subscribe)">
          <label class="field">
            <span>{{ t('discovery.organization') }}</span>
            <input v-model.trim="draft.namespace" required maxlength="255" :disabled="submitting" />
          </label>
          <label class="field">
            <span>{{ t('discovery.target') }}</span>
            <select v-model="draft.targetGroupId" :disabled="submitting">
              <option :value="null">{{ t('form.noGroup') }}</option>
              <option v-for="group in groups" :key="group.id" :value="group.id">{{ group.path }}</option>
            </select>
          </label>
          <label class="field">
            <span>{{ t('discovery.hours') }}</span>
            <input v-model.number="draft.intervalHours" type="number" required min="1" max="8760" :disabled="submitting" />
          </label>
          <label class="field">
            <span>{{ t('discovery.status') }}</span>
            <select v-model="draft.enabled" :disabled="submitting">
              <option :value="true">{{ t('discovery.enabled') }}</option>
              <option :value="false">{{ t('discovery.paused') }}</option>
            </select>
          </label>
          <button class="button button--secondary" :disabled="submitting || !draft.namespace">
            {{ t('discovery.add') }}
          </button>
        </form>
        <article v-for="item in sources" :key="item.id" class="row" :class="{ current: source?.id === item.id }">
          <div>
            <strong>{{ providerLabel(item.provider) }} / {{ item.namespace }}</strong>
            · {{ t(item.enabled ? 'discovery.enabled' : 'discovery.paused') }}
            · {{ t('discovery.interval', { hours: item.intervalHours }) }}
            <small v-if="item.enabled && item.nextDueAt">{{ t('discovery.due') }} {{ formatDateTime(item.nextDueAt) }}</small>
            <small v-if="item.latestState">{{ t(`discovery.${item.latestState}`) }} {{ item.failureCode }}</small>
          </div>
          <div>
            {{ item.targetGroupId ? groups.find(g => g.id === item.targetGroupId)?.path ?? item.targetGroupId : t('form.noGroup') }}
            <small>{{ t('discovery.access', { count: item.inheritedAccess }) }}</small>
          </div>
          <div class="controls">
            <button v-if="item.latestScanId" class="text-button" :disabled="submitting"
              @click="run(() => showScan(item.latestScanId))">{{ t('discovery.latest') }}</button>
            <button v-if="item.lastCompleteScanId && item.lastCompleteScanId !== item.latestScanId"
              class="text-button" :disabled="submitting" @click="run(() => showScan(item.lastCompleteScanId))">
              {{ t('discovery.previous') }}
            </button>
            <button class="text-button" :disabled="submitting" @click="run(() => changeEnabled(item))">
              {{ t(item.enabled ? 'discovery.pause' : 'discovery.resume') }}
            </button>
            <button class="button button--secondary" :disabled="submitting || !item.enabled || active(item.latestState)"
              @click="run(() => start(item))">{{ t('discovery.start') }}</button>
          </div>
        </article>
      </section>

      <section v-if="scan" aria-labelledby="review-title">
        <h2 id="review-title">{{ t('discovery.preview') }} · {{ source?.namespace }}</h2>
        <p role="status">
          {{ t(`discovery.${scan.state}`) }} · {{ formatDateTime(scan.createdAt) }}
          <template v-if="scan.finishedAt"> – {{ formatDateTime(scan.finishedAt) }}</template>
          · {{ t('discovery.total', { count: scan.total }) }}
        </p>
        <p v-if="scan.failureCode" class="error-banner">{{ scan.failureCode }}</p>
        <p v-if="!scan.importable || scan.state !== 'COMPLETE'" class="field-hint">{{ t('discovery.blocked') }}</p>
        <article v-for="entry in scan.items" :key="entry.projectId" class="row">
          <label class="project">
            <input type="checkbox" :disabled="!eligible(entry)" :checked="selected.has(entry.projectId)"
              @change="toggle(entry)" />
            <span>
              <strong>{{ entry.fullName }}</strong> · {{ entry.defaultBranch ?? '—' }}
              <small>{{ entry.repositoryUrl }}</small>
            </span>
          </label>
          <div>{{ reasons(entry) }}</div>
          <label v-if="selected.has(entry.projectId)" class="field">
            <span>{{ t('discovery.name') }}</span>
            <input v-model="selected.get(entry.projectId)!.name" data-test="override" maxlength="200"
              :placeholder="defaultName(entry)" :disabled="!editable" />
          </label>
        </article>
        <p v-if="conflicts.length" class="field-error" role="alert">{{ t('discovery.conflict') }}</p>
        <div class="controls">
          <button class="text-button" :disabled="submitting || !offset"
            @click="run(() => showScan(scan!.id, offset - api.pageSize))">{{ t('discovery.back') }}</button>
          <span>{{ Math.floor(offset / api.pageSize) + 1 }} / {{ Math.max(1, Math.ceil(scan.total / api.pageSize)) }}</span>
          <button class="text-button" data-test="next" :disabled="submitting || offset + api.pageSize >= scan.total"
            @click="run(() => showScan(scan!.id, offset + api.pageSize))">{{ t('discovery.next') }}</button>
          <span role="status">{{ t('discovery.selected', { count: selected.size, max: maxBatch }) }}</span>
          <button class="button button--primary" data-test="import-selected" :disabled="!canImport" @click="submit">
            {{ t('discovery.import') }}
          </button>
        </div>
      </section>

      <section v-if="recent.length || receipt">
        <h2>{{ t('discovery.recent') }}</h2>
        <label class="field">
          <span>{{ t('discovery.receipt') }}</span>
          <select data-test="recent" :disabled="submitting" :value="receipt?.id ?? ''"
            @change="run(() => showReceipt(($event.target as HTMLSelectElement).value))">
            <option value="" disabled>{{ t('discovery.choose') }}</option>
            <option v-for="result in recent" :key="result.id" :value="result.id">{{ result.id }}</option>
          </select>
        </label>
        <template v-if="receipt">
          <small>{{ t('discovery.scan') }} {{ receipt.scanId }}</small>
          <article v-for="item in receipt.items" :key="item.projectId" class="row">
            <div>
              <strong>{{ item.name }}</strong> · #{{ item.projectId }}
              <small v-if="item.serviceId">
                <RouterLink :to="'/services/' + item.serviceId">{{ item.serviceId }}</RouterLink>
              </small>
            </div>
            <div>
              {{ t(`discovery.${item.state}`) }}
              <small v-if="item.errorCode" class="field-error">{{ item.errorCode }}</small>
            </div>
            <div v-if="item.jobId">
              {{ statusLabel(item.jobStatus) }}
              <small>{{ item.jobId }}</small>
            </div>
          </article>
          <button v-if="receipt.items.some(item => item.state === 'FAILED')" class="button button--secondary"
            data-test="retry" :disabled="submitting || processing(receipt)" @click="run(retry)">
            {{ t('discovery.retry') }}
          </button>
        </template>
      </section>
    </template>
  </section>
</template>

<style scoped>
.discovery section {
  display: grid;
  gap: 1rem;
  min-width: 0;
  overflow-wrap: anywhere;
  border-top: 1px solid var(--line-strong);
  padding-top: 1rem;
}
.controls, .project {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 1rem;
}
form.controls { align-items: end; }
.field { min-width: 0; max-width: 100%; }
.row {
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) minmax(0, 1fr) minmax(0, 1.4fr);
  align-items: center;
  gap: 1rem;
  border-top: 1px solid var(--line);
  padding: .8rem;
}
.current { background: var(--accent-soft); }
.project { flex-wrap: nowrap; }
.project input { accent-color: var(--accent); }
small { display: block; margin-top: .25rem; color: var(--text-muted); }
.field-error { color: var(--danger-text); }
@media (max-width: 760px) {
  .row { grid-template-columns: minmax(0, 1fr); gap: .5rem; }
}
</style>
