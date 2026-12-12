<script setup lang="ts">
import { computed, nextTick, onMounted, ref, shallowRef, watch } from 'vue'
import { listServices } from '@/api/catalog'
import { loadLandscape, type LandscapeRequest } from '@/api/diagram'
import { listServiceGroups } from '@/api/groups'
import type { CatalogService, ServiceGroup, VerifiedDiagram } from '@/api/types'
import EvidenceList from '@/components/EvidenceList.vue'
import LandscapeViewport from '@/components/LandscapeViewport.vue'
import { evidenceFor } from '@/lib/architecture'
import type { DiagramSelection } from '@/lib/diagramSelection'
import { useI18n } from '@/i18n'
import { groupOptions } from '@/lib/groups'
import { projectionAvailabilityMessageKey } from '@/lib/projectionAvailability'

const { t } = useI18n()
const layers = { COMBINED: 'map.combined', REST: 'map.rest', KAFKA: 'map.kafka', DATA: 'map.data' } as const
const services = shallowRef<CatalogService[]>([])
const groups = shallowRef<ServiceGroup[]>([])
const selectionLimit = 50
const search = ref('')
const groupId = ref('')
const selectedIds = ref<string[]>([])
const focus = ref('')
const depth = ref(1)
const layer = ref<LandscapeRequest['type']>('COMBINED')
const catalogLoading = ref(true)
const catalogError = ref('')
const loading = ref(false)
const error = ref('')
const revision = ref(0)
const mobileFiltersOpen = ref(false)
const diagram = shallowRef<VerifiedDiagram | null>(null)
const selection = ref<DiagramSelection | null>(null)
const selectedEvidence = computed(() => evidenceFor(diagram.value, selection.value?.evidenceIds ?? []))
const filterToggle = ref<HTMLButtonElement>()
const evidencePanel = ref<HTMLElement>()
const backButton = ref<HTMLButtonElement>()
const mapPanel = ref<HTMLElement>()
const availability = computed(() => projectionAvailabilityMessageKey(diagram.value?.projectionAvailability))
const members = computed(() => {
  const group = groups.value.find(item => item.id === groupId.value)
  if (!group) return services.value
  const subtree = new Set(groups.value.filter(item =>
    item.id === group.id || item.path.startsWith(group.path + '/')).map(item => item.id))
  return services.value.filter(item => item.groupId && subtree.has(item.groupId))
})
const selected = computed(() => members.value.filter(item => selectedIds.value.includes(item.id)))
const matches = computed(() => {
  const term = search.value.trim().toLocaleLowerCase()
  return members.value.filter(item => item.name.toLocaleLowerCase().includes(term))
})
const remainingMatches = computed(() => matches.value.filter(item => !selectedIds.value.includes(item.id)))
function addMatches() {
  const available = selectionLimit - selectedIds.value.length
  selectedIds.value = [...selectedIds.value, ...remainingMatches.value.slice(0, available).map(item => item.id)]
}
watch(members, items => {
  search.value = ''
  const oversized = items.length > selectionLimit
  selectedIds.value = oversized ? [] : items.map(item => item.id)
  if (oversized) mobileFiltersOpen.value = true
}, { flush: 'sync' })
watch(selected, items => {
  if (!items.some(item => item.id === focus.value)) focus.value = ''
}, { flush: 'sync' })

watch(focus, id => {
  if (!id) depth.value = 1
}, { flush: 'sync' })

watch(selection, item => {
  if (!item) return
  mobileFiltersOpen.value = false
  backButton.value?.focus({ preventScroll: true })
  evidencePanel.value?.scrollIntoView?.({ block: 'nearest' })
}, { flush: 'post' })

async function returnToMap() {
  const target = mapPanel.value?.querySelector<SVGElement>('.archmind-selectable[aria-pressed="true"]')
  selection.value = null
  await nextTick()
  target?.focus({ preventScroll: true })
  mapPanel.value?.scrollIntoView?.({ block: 'nearest' })
}

function closeFilters(event?: KeyboardEvent) {
  if (!mobileFiltersOpen.value) return
  event?.preventDefault()
  mobileFiltersOpen.value = false
  filterToggle.value?.focus()
}

async function loadCatalog() {
  catalogLoading.value = true
  catalogError.value = ''
  try {
    const [catalog, tree] = await Promise.all([listServices(), listServiceGroups()])
    groups.value = groupOptions(tree)
    services.value = catalog.filter(item => item.active)
  } catch (cause) {
    catalogError.value = cause instanceof Error ? cause.message : t('chat.servicesLoadError')
  } finally {
    catalogLoading.value = false
  }
}

onMounted(loadCatalog)
watch([selected, layer, focus, depth, revision], async (_, __, onCleanup) => {
  selection.value = null
  diagram.value = null
  error.value = ''
  loading.value = false
  const serviceIds = selected.value.map(item => item.id)
  if (!serviceIds.length || serviceIds.length > selectionLimit) return

  const controller = new AbortController()
  onCleanup(() => controller.abort())
  loading.value = true
  try {
    const result = await loadLandscape({
      serviceIds, type: layer.value, focusServiceId: focus.value || null, depth: depth.value,
    }, controller.signal)
    if (!controller.signal.aborted) diagram.value = result
  } catch (cause) {
    if (!controller.signal.aborted) error.value = cause instanceof Error ? cause.message : t('map.loadError')
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
})
</script>

<template>
  <section class="page-section landscape">
    <header class="map-heading">
      <h1>{{ t('map.title') }}</h1>
      <div v-if="services.length" class="map-layers" role="group" :aria-label="t('map.layer')">
        <button v-for="(label, value) in layers" :key="value" :value="value"
          :aria-pressed="layer === value" @click="layer = value">{{ t(label) }}</button>
      </div>
    </header>
    <p v-if="catalogLoading" role="status">{{ t('chat.loadingCatalog') }}</p>
    <p v-else-if="catalogError" class="error-banner" role="alert">
      {{ catalogError }} <button class="text-button" @click="loadCatalog">{{ t('common.tryAgain') }}</button>
    </p>
    <p v-else-if="!services.length">{{ t('chat.noActiveServices') }}</p>
    <div v-else class="landscape-layout">
      <aside v-show="!selection" class="map-filters" :class="{ 'map-filters--mobile-open': mobileFiltersOpen }"
        @keydown.esc="closeFilters">
        <button ref="filterToggle" class="map-filters__mobile-toggle" :aria-expanded="mobileFiltersOpen"
          aria-controls="map-filters-body" @click="mobileFiltersOpen = !mobileFiltersOpen">
          {{ t('map.scope') }}
          <span class="map-count">{{ selected.length }} / {{ selectionLimit }}</span>
          <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
            <path d="m4 6 4 4 4-4" fill="none" stroke="currentColor" stroke-width="1.6" />
          </svg>
        </button>
        <div id="map-filters-body" class="map-filters__body">
          <h2>{{ t('map.scope') }} <span class="map-count">{{ selected.length }} / {{ selectionLimit }}</span></h2>
          <label>{{ t('map.group') }}
            <select v-model="groupId" name="group">
              <option value="">{{ t('map.allGroups') }}</option>
              <option v-for="group in groups" :key="group.id" :value="group.id">{{ group.path }}</option>
            </select>
          </label>
          <div role="group" :aria-label="t('map.scope')">
            <div class="map-search">
              <svg width="16" height="16" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
                <circle cx="8.5" cy="8.5" r="5.8" /><path d="m13 13 4.5 4.5" />
              </svg>
              <input v-model="search" type="search" :aria-label="t('scope.search')" :placeholder="t('scope.search')">
            </div>
            <div class="scope-actions">
              <button v-if="remainingMatches.length <= selectionLimit - selectedIds.length" class="text-button"
                :disabled="!remainingMatches.length" @click="addMatches">
                {{ search.trim() ? t('scope.addMatches') : t('chat.selectAll') }}
              </button>
              <button class="text-button" :disabled="!selected.length" @click="selectedIds = []">{{ t('chat.clear') }}</button>
            </div>
            <div class="scope-list">
              <label v-for="item in matches" :key="item.id">
                <input v-model="selectedIds" type="checkbox" :value="item.id"
                  :disabled="selectedIds.length >= selectionLimit && !selectedIds.includes(item.id)">
                {{ item.name }}
              </label>
              <span v-if="members.length && !matches.length">{{ t('scope.noMatches') }}</span>
              <span v-else-if="!members.length">{{ t('chat.noActiveServices') }}</span>
            </div>
          </div>
          <label class="map-focus">{{ t('map.focus') }}
            <select v-model="focus" name="focus" :disabled="!selected.length">
              <option value="">{{ t('map.overview') }}</option>
              <option v-for="item in selected" :key="item.id" :value="item.id">{{ item.name }}</option>
            </select>
          </label>
          <template v-if="focus">
            <label>{{ t('map.depth') }}
              <select v-model.number="depth" name="depth" aria-describedby="map-hop-hint">
                <option :value="1">{{ t('map.one') }}</option>
                <option :value="2">{{ t('map.two') }}</option>
              </select>
            </label>
            <small id="map-hop-hint">{{ t('map.hopHint') }}</small>
          </template>
          <button class="button button--primary map-filters__done" @click="closeFilters()">{{ t('chat.done') }}</button>
        </div>
      </aside>
      <aside v-if="selection" ref="evidencePanel" class="map-evidence" aria-live="polite" @keydown.esc.prevent="returnToMap">
        <button ref="backButton" class="text-button" @click="returnToMap">
          <span aria-hidden="true">←</span> {{ t('map.back') }}
        </button>
        <h2 :aria-label="t('diagram.selectionTitle', { label: selection.label })">{{ selection.label }}</h2>
        <EvidenceList v-if="selectedEvidence.length" :key="selection.id" :evidence="selectedEvidence" />
        <p v-else class="inline-notice">{{ t('diagram.selectionEmpty') }}</p>
      </aside>
      <div ref="mapPanel" class="map-panel">
        <LandscapeViewport v-if="diagram?.nodes.length && !availability" v-model:selection="selection" :diagram="diagram" />
        <div v-else class="map-state">
          <p v-if="!selected.length" class="inline-notice">{{ members.length > selectionLimit ? t('map.chooseScope') : t('chat.selectAtLeastOne') }}</p>
          <p v-else-if="loading" role="status">{{ t('map.loading') }}</p>
          <p v-else-if="error" class="error-banner" role="alert">
            {{ error }} <button class="text-button" @click="revision++">{{ t('common.tryAgain') }}</button>
          </p>
          <p v-else-if="availability" class="inline-notice" role="status">
            {{ t(availability) }} <button class="text-button" @click="revision++">{{ t('common.refresh') }}</button>
          </p>
          <p v-else role="status">{{ t('map.empty') }}</p>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.landscape { padding-top: 2rem; }
.map-heading, .map-filters h2, .map-filters__mobile-toggle, .scope-actions {
  display: flex; align-items: center; justify-content: space-between; gap: .65rem;
}
.map-heading { margin-bottom: 1.4rem; }
.map-heading h1 { margin: 0; }
.map-layers {
  display: flex; padding: .22rem; gap: .2rem; background: var(--panel-soft);
  border: 1px solid var(--line); border-radius: var(--radius-lg);
}
.map-layers button {
  border: 0; background: transparent; border-radius: var(--radius);
  padding: .55rem 1rem; color: var(--text-muted); font: 600 .85rem var(--font-sans); cursor: pointer;
  transition: background var(--transition), color var(--transition);
}
.map-layers button[aria-pressed=false]:hover { color: var(--text); background: var(--panel); }
.map-layers [aria-pressed=true] { background: var(--accent); color: var(--accent-ink); box-shadow: var(--shadow); }
.landscape-layout {
  display: grid; grid-template-columns: minmax(16rem, 18rem) minmax(0, 1fr); gap: 1.25rem; align-items: start;
}
.map-filters, .map-evidence, .map-panel {
  min-width: 0; background: var(--panel); border: 1px solid var(--line);
  border-radius: var(--radius-lg); box-shadow: var(--shadow-raised); scroll-margin-top: 6rem;
}
.map-state {
  display: grid; place-items: center; min-height: clamp(22rem, 52vh, 42rem);
  padding: 1.25rem; color: var(--text-muted); text-align: center;
}
.map-filters__body { display: grid; grid-template-columns: minmax(0, 1fr); gap: .85rem; padding: 1rem; }
.map-filters h2, .map-filters__mobile-toggle {
  margin: 0; font: 600 .98rem var(--font-sans); color: var(--text);
}
.map-count {
  padding: .25rem .55rem; border-radius: var(--radius-pill); margin-left: auto;
  white-space: nowrap; font: 600 .75rem var(--font-mono); color: var(--accent); background: var(--accent-soft);
}
.map-filters__body > label { display: grid; gap: .35rem; font-size: .82rem; font-weight: 600; color: var(--text-muted); }
.map-filters select, .map-search input {
  min-width: 0; width: 100%; padding: .55rem .65rem; border: 1px solid var(--line-strong);
  border-radius: var(--radius); background: var(--bg-raised); color: var(--text);
  font: 400 .88rem/1.35 var(--font-sans); text-overflow: ellipsis;
}
.map-search { position: relative; }
.map-search svg { position: absolute; left: .65rem; top: 50%; transform: translateY(-50%); color: var(--text-muted); pointer-events: none; }
.map-search input { padding-left: 2.05rem; }
.scope-actions { margin: .45rem 0; flex-wrap: wrap; }
.scope-actions button:last-child { margin-left: auto; }
.scope-list { display: grid; gap: .18rem; max-height: 16rem; overflow: auto; }
.scope-list label {
  display: flex; align-items: center; gap: .55rem; padding: .45rem .55rem; cursor: pointer;
  overflow-wrap: anywhere; font-size: .88rem; line-height: 1.35; border-radius: var(--radius-sm);
  transition: background var(--transition);
}
.scope-list input { width: 1rem; height: 1rem; flex: none; margin: 0; accent-color: var(--accent); }
.scope-list label:has(:checked) { background: var(--accent-soft); color: var(--accent-strong); }
.scope-list label:hover { background: var(--panel-soft); }
.scope-list label:has(:disabled) { opacity: .6; cursor: default; }
.map-focus { padding-top: .85rem; border-top: 1px solid var(--line); }
.map-filters small, .scope-list span { color: var(--text-muted); font-size: .82rem; line-height: 1.45; }
.map-evidence { padding: 1rem; overflow-wrap: anywhere; }
.map-evidence h2 { font: 500 1.28rem/1.25 var(--font-serif); margin: .85rem 0; }
.map-evidence :deep(.evidence-section) { padding-top: .85rem; }
.map-evidence :deep(.evidence-list) { grid-template-columns: minmax(0, 1fr); max-height: 50vh; overflow: auto; }
.map-evidence :deep(.evidence-card) { padding: .8rem; box-shadow: none; }
.map-evidence :deep(.repository-context), .map-evidence :deep(.evidence-path) { white-space: normal; }
.map-evidence :deep(.evidence-meta), .map-evidence :deep(.evidence-card__topline) { flex-wrap: wrap; }
.map-filters__mobile-toggle, .map-filters__done { display: none; }
@media (max-width: 760px) {
  .landscape { padding-top: 1.25rem; }
  .map-heading { flex-direction: column; align-items: stretch; gap: 1rem; margin-bottom: .85rem; }
  .map-layers button { flex: 1 0 auto; padding: .65rem .4rem; font-size: .82rem; }
}
@media (max-width: 920px) {
  .landscape-layout { grid-template-columns: minmax(0, 1fr); gap: .85rem; }
  .map-filters__mobile-toggle {
    display: flex; width: 100%; padding: .85rem 1rem; border: 0; background: transparent; cursor: pointer;
  }
  .map-filters__mobile-toggle[aria-expanded=true] svg { transform: rotate(180deg); }
  .map-filters:not(.map-filters--mobile-open) .map-filters__body, .map-filters h2 { display: none; }
  .map-filters__body { padding-top: 0; }
  .map-filters__done { display: flex; }
  .map-filters select, .map-search input { font-size: 1rem; }
  .scope-list label { min-height: 2.6rem; }
  .map-evidence :deep(.evidence-list) { max-height: 32vh; }
}
</style>
