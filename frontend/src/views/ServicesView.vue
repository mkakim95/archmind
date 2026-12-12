<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, provide, ref, watch } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { session, signedInAs } from '@/auth/session'
import GroupForm from '@/components/GroupForm.vue'
import IndexingFailureDialog from '@/components/IndexingFailureDialog.vue'
import OdometerNumber from '@/components/OdometerNumber.vue'
import ServiceCard from '@/components/ServiceCard.vue'
import ServiceForm from '@/components/ServiceForm.vue'
import ServiceGroupNode from '@/components/ServiceGroupNode.vue'
import { serviceTreeKey } from '@/components/serviceTree'
import {
  changeServiceActivation,
  createService,
  listServices,
  updateService,
} from '@/api/catalog'
import {
  createServiceGroup,
  deleteServiceGroup,
  listServiceGroups,
  updateServiceGroup,
} from '@/api/groups'
import { ApiClientError } from '@/api/http'
import { listActiveIndexingJobs, requestReindex } from '@/api/indexing'
import type {
  CatalogIndexingStatus,
  CatalogService,
  IndexingJob,
  ServiceDraft,
  ServiceGroup,
  ServiceGroupDraft,
} from '@/api/types'
import { useBoundedPoll } from '@/composables/useBoundedPoll'
import { useI18n } from '@/i18n'
import { statusLabel, statusTone } from '@/lib/format'
import { buildCatalogTree } from '@/lib/groups'

const { t } = useI18n()
const services = ref<CatalogService[]>([])
const groups = ref<ServiceGroup[]>([])
const loading = ref(true)
const loadError = ref('')
const formOpen = ref(false)
const editorDialog = ref<HTMLDialogElement | null>(null)
const editingService = ref<CatalogService | null>(null)
const saving = ref(false)
const formError = ref('')
const fieldErrors = ref<Record<string, string>>({})
const groupFormOpen = ref(false)
const groupDialog = ref<HTMLDialogElement | null>(null)
const editingGroup = ref<ServiceGroup | null>(null)
const groupParent = ref<ServiceGroup | null>(null)
const savingGroup = ref(false)
const groupFormError = ref('')
const groupFieldErrors = ref<Record<string, string>>({})
const actionId = ref('')
const actionError = ref('')
const pollingError = ref('')
const notice = ref('')
const reindexNoticeServiceId = ref('')
const failureService = ref<CatalogService | null>(null)
interface CatalogPosition {
  username: string | null
  status: CatalogIndexingStatus | null
  query: string
  expanded: string[]
  expandedGroups: string[]
  knownGroups: string[]
  top: number
}
const previous: CatalogPosition | undefined = window.history.state?.catalogPosition
const position = previous?.username === signedInAs.value ? previous : undefined
const expandedIds = ref(new Set<string>(position?.expanded))
const expandedGroupIds = ref(new Set<string>(position?.expandedGroups))
const seenGroupIds = ref(new Set<string>(position?.knownGroups))
let restoreTop = position?.top

const ACTIVE_INDEXING_STATUSES: ReadonlySet<CatalogIndexingStatus> = new Set([
  'PENDING',
  'RUNNING',
  'EMBEDDING_PENDING',
])
const NOTICE_DURATION_MS = 5_000
let noticeTimer: ReturnType<typeof setTimeout> | undefined
const activeCount = computed(() => services.value.filter((service) => service.active).length)
const statusFilter = ref<CatalogIndexingStatus | null>(position?.status ?? null)
const searchQuery = ref(position?.query ?? '')
const query = computed(() => searchQuery.value.trim().toLowerCase())
const filtering = computed(() => Boolean(query.value || statusFilter.value))
const filtersOpen = ref(false)
const searchField = ref<HTMLInputElement>()
const searchMatches = computed(() => query.value
  ? services.value.filter(service => service.name.toLowerCase().includes(query.value)
    || service.repositoryUrl.toLowerCase().includes(query.value))
  : services.value,
)

function resetFilters() {
  searchQuery.value = ''
  statusFilter.value = null
  filtersOpen.value = false
  searchField.value?.focus()
}

const statusCounts = computed(() => {
  const counts = new Map<CatalogIndexingStatus, number>()
  // Keep the controls stable as the user types, even for a selected status with no matches.
  for (const service of services.value) counts.set(service.lastIndexingStatus, 0)
  for (const { lastIndexingStatus: status } of searchMatches.value) {
    counts.set(status, (counts.get(status) ?? 0) + 1)
  }
  return counts
})
watch(statusCounts, counts => {
  if (statusFilter.value && !counts.has(statusFilter.value)) statusFilter.value = null
})
const tree = computed(() => {
  if (!filtering.value) return buildCatalogTree(groups.value, services.value)
  // Show matches even when their parent group is collapsed.
  const matches = statusFilter.value
    ? searchMatches.value.filter(service => service.lastIndexingStatus === statusFilter.value)
    : searchMatches.value
  return { roots: [], ungrouped: matches }
})
const activeJobs = ref<IndexingJob[]>([])
const activeJobByService = computed(() => {
  const byService = new Map<string, IndexingJob>()
  activeJobs.value.forEach((job) => {
    if (!byService.has(job.serviceId)) byService.set(job.serviceId, job)
  })
  return byService
})
/** Matches no real signature: those are empty or carry a job id and a status. */
const UNREAD_SIGNATURE = 'unread'
/** What an answer of "nothing is running" looks like. */
const NO_ACTIVE_JOBS_SIGNATURE = ''
/**
 * What the last poll saw, as one comparable value.
 *
 * <p>The catalog rows only change when a run starts, changes state, or ends, so the expensive
 * read is made conditional on this signature moving. In the steady state one small request per
 * tick answers for the whole catalog.
 */
let lastJobSignature = UNREAD_SIGNATURE

const statusPoller = useBoundedPoll(pollActiveIndexing, {
  // The catalog keeps watching even when nothing is running: an index started by a push to a
  // repository, or from another browser, should appear here without a manual refresh. The
  // cadence relaxes on its own while nothing happens.
  shouldContinue: () => true,
  onValue: () => {
    pollingError.value = ''
  },
  onError: (error) => {
    pollingError.value = errorMessage(error, t('services.liveStatusError'))
  },
})

provide(serviceTreeKey, {
  isGroupExpanded,
  toggleGroup,
  isServiceExpanded: isExpanded,
  toggleService: toggleExpanded,
  busyServiceId: () => actionId.value,
  activeJob: (serviceId: string) => activeJobByService.value.get(serviceId) ?? null,
  addSubgroup: openCreateSubgroup,
  editGroup: openEditGroup,
  deleteGroup: removeGroup,
  editService: openEdit,
  activateService: toggleActivation,
  reindexService: reindex,
  showFailure: (service: CatalogService) => {
    failureService.value = service
  },
})

onBeforeRouteLeave((_to, from) => {
  // On a pop navigation the browser already points at the destination entry.
  const entry = window.history.state
  if (entry?.current !== from.fullPath) return
  const catalogPosition: CatalogPosition = {
    username: signedInAs.value, status: statusFilter.value, query: searchQuery.value,
    expanded: [...expandedIds.value], expandedGroups: [...expandedGroupIds.value],
    knownGroups: [...seenGroupIds.value], top: window.scrollY,
  }
  window.history.replaceState({ ...entry, catalogPosition }, '')
})
onMounted(load)
onBeforeUnmount(clearNotice)
watch(formOpen, async (open) => {
  if (!open) return
  await nextTick()
  if (editorDialog.value && !editorDialog.value.open) {
    editorDialog.value.showModal()
    editorDialog.value.querySelector<HTMLElement>('[autofocus]')?.focus()
  }
})
watch(groupFormOpen, async (open) => {
  if (!open) return
  await nextTick()
  if (groupDialog.value && !groupDialog.value.open) {
    groupDialog.value.showModal()
    groupDialog.value.querySelector<HTMLElement>('[autofocus]')?.focus()
  }
})

async function load() {
  statusPoller.stop()
  loading.value = true
  loadError.value = ''
  pollingError.value = ''
  try {
    const [loadedGroups, loadedServices] = await Promise.all([listServiceGroups(), listServices()])
    groups.value = loadedGroups
    services.value = loadedServices
    pruneExpanded()
    expandGroupsByDefault()
    clearFinishedReindexNotice()
    beginLiveStatusPolling(true)
  } catch (error) {
    loadError.value = errorMessage(error, t('services.loadError'))
  } finally {
    loading.value = false
  }
  if (restoreTop !== undefined && !loadError.value) {
    const top = restoreTop
    restoreTop = undefined
    await nextTick()
    if (window.history.state?.current === '/services') window.scrollTo(0, top)
  }
}

async function reloadGroups() {
  groups.value = await listServiceGroups()
  expandGroupsByDefault()
}

function isExpanded(serviceId: string): boolean {
  return expandedIds.value.has(serviceId)
}

function toggleExpanded(serviceId: string) {
  if (expandedIds.value.has(serviceId)) expandedIds.value.delete(serviceId)
  else expandedIds.value.add(serviceId)
}

function isGroupExpanded(groupId: string): boolean {
  return expandedGroupIds.value.has(groupId)
}

function toggleGroup(groupId: string) {
  if (expandedGroupIds.value.has(groupId)) expandedGroupIds.value.delete(groupId)
  else expandedGroupIds.value.add(groupId)
}

/**
 * A group opens the first time it appears, and a group the operator collapsed
 * stays collapsed across later refreshes.
 */
function expandGroupsByDefault() {
  const known = new Set(groups.value.map((group) => group.id))
  expandedGroupIds.value.forEach((id) => {
    if (!known.has(id)) expandedGroupIds.value.delete(id)
  })
  groups.value.forEach((group) => {
    if (!seenGroupIds.value.has(group.id)) expandedGroupIds.value.add(group.id)
  })
  seenGroupIds.value = known
}

function pruneExpanded() {
  const known = new Set(services.value.map((service) => service.id))
  expandedIds.value.forEach((id) => {
    if (!known.has(id)) expandedIds.value.delete(id)
  })
}

function openCreate() {
  editingService.value = null
  clearFormError()
  formOpen.value = true
}

function openEdit(service: CatalogService) {
  editingService.value = service
  clearFormError()
  formOpen.value = true
}

function closeForm() {
  if (saving.value) return
  if (editorDialog.value?.open) {
    editorDialog.value.close()
    return
  }
  finishClosingForm()
}

function finishClosingForm() {
  formOpen.value = false
  editingService.value = null
  clearFormError()
}

async function save(draft: ServiceDraft) {
  saving.value = true
  clearFormError()
  try {
    const saved = editingService.value
      ? await updateService(editingService.value.id, draft)
      : await createService(draft)
    upsert(saved)
    expandedIds.value.add(saved.id)
    if (saved.groupId) expandedGroupIds.value.add(saved.groupId)
    beginLiveStatusPolling()
    showNotice(
      editingService.value
        ? t('services.updated', { name: saved.name })
        : t('services.registered', { name: saved.name }),
    )
    if (editorDialog.value?.open) editorDialog.value.close()
    else finishClosingForm()
  } catch (error) {
    formError.value = errorMessage(error, t('services.saveError'))
    if (error instanceof ApiClientError) fieldErrors.value = error.fieldErrors
  } finally {
    saving.value = false
  }
}

function openCreateGroup() {
  editingGroup.value = null
  groupParent.value = null
  clearGroupFormError()
  groupFormOpen.value = true
}

function openCreateSubgroup(parent: ServiceGroup) {
  editingGroup.value = null
  groupParent.value = parent
  clearGroupFormError()
  groupFormOpen.value = true
}

function openEditGroup(group: ServiceGroup) {
  editingGroup.value = group
  groupParent.value = null
  clearGroupFormError()
  groupFormOpen.value = true
}

function closeGroupForm() {
  if (savingGroup.value) return
  if (groupDialog.value?.open) {
    groupDialog.value.close()
    return
  }
  finishClosingGroupForm()
}

function finishClosingGroupForm() {
  groupFormOpen.value = false
  editingGroup.value = null
  groupParent.value = null
  clearGroupFormError()
}

async function saveGroup(draft: ServiceGroupDraft) {
  savingGroup.value = true
  clearGroupFormError()
  try {
    const saved = editingGroup.value
      ? await updateServiceGroup(editingGroup.value.id, draft)
      : await createServiceGroup(draft)
    await reloadGroups()
    if (editingGroup.value) services.value = await listServices()
    expandedGroupIds.value.add(saved.id)
    showNotice(
      editingGroup.value
        ? t('groups.updated', { name: saved.name })
        : t('groups.created', { name: saved.name }),
    )
    if (groupDialog.value?.open) groupDialog.value.close()
    else finishClosingGroupForm()
  } catch (error) {
    groupFormError.value = errorMessage(error, t('groups.saveError'))
    if (error instanceof ApiClientError) groupFieldErrors.value = error.fieldErrors
  } finally {
    savingGroup.value = false
  }
}

async function removeGroup(group: ServiceGroup) {
  actionError.value = ''
  try {
    await deleteServiceGroup(group.id)
    await reloadGroups()
    showNotice(t('groups.deleted', { name: group.name }))
  } catch (error) {
    actionError.value = errorMessage(error, t('groups.deleteError'))
  }
}

async function toggleActivation(service: CatalogService) {
  actionId.value = service.id
  actionError.value = ''
  try {
    const updated = await changeServiceActivation(service.id, !service.active)
    upsert(updated)
    beginLiveStatusPolling()
    showNotice(
      t('services.activationChanged', {
        name: updated.name,
        state: t(updated.active ? 'services.activeState' : 'services.inactiveState'),
      }),
    )
  } catch (error) {
    actionError.value = errorMessage(error, t('services.activationError'))
  } finally {
    actionId.value = ''
  }
}

async function reindex(service: CatalogService) {
  const isInitialIndex = !service.lastIndexedCommit?.trim()
  actionId.value = service.id
  actionError.value = ''
  showNotice('')
  try {
    const receipt = await requestReindex(service.id)
    const current = services.value.find((item) => item.id === service.id)
    if (current) current.lastIndexingStatus = 'PENDING'
    beginLiveStatusPolling()
    showNotice(
      receipt.accepted
        ? t(isInitialIndex ? 'services.indexRequested' : 'services.reindexRequested', {
            name: service.name,
          })
        : t(isInitialIndex ? 'services.indexQueued' : 'services.reindexQueued', {
            name: service.name,
          }),
      service.id,
    )
  } catch (error) {
    actionError.value = errorMessage(
      error,
      t(isInitialIndex ? 'services.indexError' : 'services.reindexError'),
    )
  } finally {
    actionId.value = ''
  }
}

/**
 * Reads the live state of every run in one request, and refreshes the catalog only when that
 * state has actually moved.
 *
 * <p>The rows a job touches — its status, the detected technologies, the indexed commit — change
 * at transitions, not between them. Polling the catalog itself, or one status endpoint per
 * service, spent a request per service per tick to re-read answers that had not changed.
 */
async function pollActiveIndexing() {
  const jobs = await listActiveIndexingJobs()
  activeJobs.value = jobs
  const signature = jobs
    .map((job) => `${job.id}:${job.status}:${job.cancellationRequested}`)
    .join('|')
  if (signature === lastJobSignature) return
  lastJobSignature = signature
  // Something moved, so the relaxed cadence is no longer the right one to be on.
  statusPoller.reset()
  services.value = await listServices()
  pruneExpanded()
  clearFinishedReindexNotice()
}

/**
 * Starts watching, or takes an already running watch back to its opening cadence.
 *
 * @param catalogIsFresh true when the caller has just read the catalog rows, so the next tick
 *   has nothing to re-read unless it finds a run in flight. An action that changed a row locally
 *   passes false, which makes that tick refresh what it made stale.
 */
function beginLiveStatusPolling(catalogIsFresh = false) {
  // Rows that claim to be indexing still have to be checked against the runs the server reports:
  // that is how a page opened after a run ended stops showing it as live.
  lastJobSignature = catalogIsFresh && !claimsIndexing()
    ? NO_ACTIVE_JOBS_SIGNATURE
    : UNREAD_SIGNATURE
  if (statusPoller.running.value) statusPoller.reset()
  else statusPoller.start()
}

function claimsIndexing(): boolean {
  return services.value.some((service) =>
    ACTIVE_INDEXING_STATUSES.has(service.lastIndexingStatus),
  )
}

function showNotice(message: string, reindexServiceId = '') {
  clearNotice()
  notice.value = message
  reindexNoticeServiceId.value = reindexServiceId
  if (message) {
    noticeTimer = setTimeout(clearNotice, NOTICE_DURATION_MS)
  }
}

function clearNotice() {
  if (noticeTimer !== undefined) {
    clearTimeout(noticeTimer)
    noticeTimer = undefined
  }
  notice.value = ''
  reindexNoticeServiceId.value = ''
}

function clearFinishedReindexNotice() {
  if (!reindexNoticeServiceId.value) return
  const service = services.value.find((item) => item.id === reindexNoticeServiceId.value)
  if (!service || !ACTIVE_INDEXING_STATUSES.has(service.lastIndexingStatus)) {
    clearNotice()
  }
}

function upsert(service: CatalogService) {
  const index = services.value.findIndex((item) => item.id === service.id)
  if (index === -1) services.value.unshift(service)
  else services.value.splice(index, 1, service)
}

function clearFormError() {
  formError.value = ''
  fieldErrors.value = {}
}

function clearGroupFormError() {
  groupFormError.value = ''
  groupFieldErrors.value = {}
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}
</script>

<template>
  <section class="page-section services-page" aria-labelledby="services-title">
    <header class="catalog-heading">
      <h1 id="services-title">{{ t('services.title') }}</h1>
      <div class="catalog-summary" role="group" :aria-label="t('services.summaryAria')">
        <div><strong><OdometerNumber :value="services.length" /></strong><span>{{ t('services.total') }}</span></div>
        <div><strong><OdometerNumber :value="groups.length" /></strong><span>{{ t('groups.total') }}</span></div>
        <div><strong><OdometerNumber :value="activeCount" /></strong><span>{{ t('services.activeInChat') }}</span></div>
      </div>
      <div class="catalog-actions">
        <RouterLink v-if="session?.discoveryAdmin" class="button button--ghost" to="/services/discovery">
          {{ t('discovery.title') }}
        </RouterLink>
        <button class="button button--secondary" type="button" @click="openCreateGroup">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 19V5h7l2 3h9v11zM12 11v5m-2.5-2.5h5" /></svg>
          {{ t('groups.newGroup') }}
        </button>
      </div>
      <button class="button button--primary catalog-register" type="button" @click="openCreate">
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14" /></svg>
        {{ t('services.register') }}
      </button>
    </header>

    <div class="catalog-tools">
      <template v-if="services.length">
        <div class="catalog-search">
          <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/></svg>
          <input ref="searchField" v-model="searchQuery" type="search" :aria-label="t('services.search')"
            :placeholder="t('services.searchPlaceholder')" />
        </div>
        <button class="button button--ghost catalog-filter-toggle" type="button"
          :aria-label="t('services.filters')" :title="t('services.filters')"
          aria-controls="catalog-statuses" :aria-expanded="filtersOpen" @click="filtersOpen = !filtersOpen">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 6h18M6 12h12M9 18h6"/></svg>
          <span>{{ t('services.filters') }}</span>
        </button>
        <div :class="{ 'catalog-statuses--open': filtersOpen }" id="catalog-statuses" class="catalog-statuses"
          role="group" :aria-label="t('details.indexingStatus')">
          <button v-for="[status, count] in statusCounts" :key="status" type="button"
            :value="status" :aria-pressed="statusFilter === status" :disabled="!count && statusFilter !== status"
            @click="statusFilter = statusFilter === status ? null : status">
            <span class="catalog-dot" :class="'catalog-dot--' + statusTone(status)" aria-hidden="true"></span>
            {{ statusLabel(status) }} <span class="catalog-count">{{ count }}</span>
          </button>
        </div>
      </template>
      <button class="catalog-refresh" type="button" :disabled="loading" :aria-busy="loading"
        :aria-label="t('services.refreshCatalog')" :title="t('services.refreshCatalog')" @click="load">
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 4v6h-6M4 20v-6h6M20 10a8 8 0 0 0-15-2M4 14a8 8 0 0 0 15 2"/></svg>
        <span v-if="!services.length">{{ t('services.refreshCatalog') }}</span>
      </button>
      <div v-if="filtering" class="catalog-results">
        <span role="status">{{ t('services.results', { count: tree.ungrouped.length, total: services.length }) }}</span>
        <span v-if="statusFilter" class="catalog-current-status">{{ statusLabel(statusFilter) }}</span>
        <button class="text-button" type="button" @click="resetFilters">{{ t('services.resetFilters') }}</button>
      </div>
    </div>

    <p v-if="notice" class="success-banner" role="status">{{ notice }}</p>
    <p v-if="actionError" class="error-banner" role="alert">{{ actionError }}</p>
    <p v-if="pollingError" class="error-banner" role="alert">{{ pollingError }}</p>
    <p v-if="statusPoller.paused.value" class="inline-notice" role="status">
      {{ t('services.pollingPaused') }}
    </p>
    <p v-if="statusPoller.exhausted.value" class="inline-notice" role="status">
      {{ t('services.pollingStopped') }}
      <button class="text-button" type="button" :disabled="loading" @click="load">
        {{ t('common.refresh') }}
      </button>
    </p>

    <div v-if="loading && !services.length && !groups.length" class="loading-panel" role="status">
      <span class="large-spinner" aria-hidden="true"></span>
      {{ t('services.loading') }}
    </div>

    <div v-else-if="loadError" class="empty-panel empty-panel--error" role="alert">
      <span class="empty-panel__icon" aria-hidden="true">!</span>
      <h2>{{ t('services.unavailable') }}</h2>
      <p>{{ loadError }}</p>
      <button class="button button--secondary" type="button" @click="load">
        {{ t('common.tryAgain') }}
      </button>
    </div>

    <div v-else-if="!services.length && !groups.length" class="empty-panel">
      <span class="empty-panel__icon" aria-hidden="true">⌁</span>
      <h2>{{ t('services.emptyTitle') }}</h2>
      <p>{{ t('services.emptyDescription') }}</p>
      <button class="button button--secondary" type="button" @click="openCreate">
        {{ t('services.registerFirst') }}
      </button>
    </div>

    <div v-else-if="filtering && !tree.ungrouped.length" class="empty-panel">
      <h2 role="status">{{ t('services.noMatches') }}</h2>
    </div>

    <div v-else class="service-grid" :inert="loading" :aria-busy="loading">
      <ServiceGroupNode v-for="node in tree.roots" :key="node.group.id" :node="node" />

      <div v-if="tree.ungrouped.length" class="ungrouped-block">
        <p v-if="tree.roots.length" class="ungrouped-block__label">{{ t('groups.ungrouped') }}</p>
        <ServiceCard
          v-for="service in tree.ungrouped"
          :key="service.id"
          :service="service"
          :show-group-path="filtering"
          :job="activeJobByService.get(service.id) ?? null"
          :expanded="isExpanded(service.id)"
          :busy="actionId === service.id"
          :locked="Boolean(actionId)"
          @toggle="toggleExpanded(service.id)"
          @edit="openEdit(service)"
          @activate="toggleActivation(service)"
          @reindex="reindex(service)"
          @failure="failureService = service"
        />
      </div>
    </div>
  </section>

  <IndexingFailureDialog
    v-if="failureService"
    :service="failureService"
    @close="failureService = null"
  />

  <dialog
    v-if="formOpen"
    ref="editorDialog"
    class="form-dialog"
    :aria-label="t('services.editorAria')"
    @cancel.prevent="closeForm"
    @close="finishClosingForm"
    @click.self="closeForm"
  >
    <aside class="form-drawer" :aria-label="t('services.editorAria')">
      <ServiceForm
        :service="editingService"
        :groups="groups"
        :busy="saving"
        :error-message="formError"
        :field-errors="fieldErrors"
        @submit="save"
        @cancel="closeForm"
      />
    </aside>
  </dialog>

  <dialog
    v-if="groupFormOpen"
    ref="groupDialog"
    class="form-dialog"
    :aria-label="t('groups.editorAria')"
    @cancel.prevent="closeGroupForm"
    @close="finishClosingGroupForm"
    @click.self="closeGroupForm"
  >
    <aside class="form-drawer" :aria-label="t('groups.editorAria')">
      <GroupForm
        :group="editingGroup"
        :groups="groups"
        :parent="groupParent"
        :busy="savingGroup"
        :error-message="groupFormError"
        :field-errors="groupFieldErrors"
        @submit="saveGroup"
        @cancel="closeGroupForm"
      />
    </aside>
  </dialog>
</template>
