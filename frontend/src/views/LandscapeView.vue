<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { listServices } from '@/api/catalog'
import { loadLandscape, type LandscapeRequest } from '@/api/diagram'
import { listServiceGroups } from '@/api/groups'
import type { CatalogService, ServiceGroup, VerifiedDiagram } from '@/api/types'
import MermaidDiagram from '@/components/MermaidDiagram.vue'
import { useI18n } from '@/i18n'
import { groupOptions } from '@/lib/groups'
import { projectionAvailabilityMessageKey } from '@/lib/projectionAvailability'

const { t } = useI18n()
const layers = { COMBINED: 'Combined', REST: 'REST', KAFKA: 'Kafka', DATA: 'Data' } as const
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
    <h1>{{ t('map.title') }}</h1>
    <p v-if="catalogLoading" role="status">{{ t('chat.loadingCatalog') }}</p>
    <p v-else-if="catalogError" class="error-banner" role="alert">
      {{ catalogError }} <button class="text-button" @click="loadCatalog">{{ t('common.tryAgain') }}</button>
    </p>
    <p v-else-if="!services.length">{{ t('chat.noActiveServices') }}</p>
    <div v-else class="landscape-layout">
      <aside class="map-filters" :class="{ 'map-filters--mobile-open': mobileFiltersOpen }">
        <button
          type="button"
          class="map-filters__mobile-toggle"
          :aria-expanded="mobileFiltersOpen"
          @click="mobileFiltersOpen = !mobileFiltersOpen"
        >
          <span>{{ t('map.scope') }} · {{ selected.length }} / {{ selectionLimit }}</span>
          <span aria-hidden="true">{{ mobileFiltersOpen ? '▴' : '▾' }}</span>
        </button>
        <label>{{ t('map.group') }}
          <select v-model="groupId" name="group">
            <option value="">{{ t('map.allGroups') }}</option>
            <option v-for="group in groups" :key="group.id" :value="group.id">{{ group.path }}</option>
          </select>
        </label>
        <fieldset>
          <legend>{{ t('map.scope') }} · {{ selected.length }} / {{ selectionLimit }}</legend>
          <input v-model="search" type="search" class="map-search"
            :aria-label="t('scope.search')" :placeholder="t('scope.search')">
          <div class="scope-actions">
            <button v-if="remainingMatches.length <= selectionLimit - selectedIds.length" class="text-button"
              :disabled="!remainingMatches.length" @click="addMatches">
              {{ search.trim() ? t('scope.addMatches') : t('chat.selectAll') }}
            </button>
            <button class="text-button" @click="selectedIds = []">{{ t('chat.clear') }}</button>
          </div>
          <div class="scope-list">
            <label v-for="item in matches" :key="item.id">
              <input v-model="selectedIds" type="checkbox" :value="item.id"
                :disabled="selectedIds.length >= selectionLimit && !selectedIds.includes(item.id)"> {{ item.name }}
            </label>
            <span v-if="members.length && !matches.length">{{ t('scope.noMatches') }}</span>
            <span v-else-if="!members.length">{{ t('chat.noActiveServices') }}</span>
          </div>
        </fieldset>
        <label>{{ t('map.focus') }}
          <select v-model="focus" name="focus">
            <option value="">{{ t('map.overview') }}</option>
            <option v-for="item in selected" :key="item.id" :value="item.id">{{ item.name }}</option>
          </select>
        </label>
        <label>{{ t('map.depth') }}
          <select v-model.number="depth" name="depth" :disabled="!focus" aria-describedby="map-hop-hint">
            <option :value="1">{{ t('map.one') }}</option>
            <option :value="2">{{ t('map.two') }}</option>
          </select>
        </label>
        <small id="map-hop-hint">{{ t('map.hopHint') }}</small>
      </aside>
      <div class="map-panel">
        <div class="map-layers" role="group" :aria-label="t('map.layer')">
          <button v-for="(label, value) in layers" :key="value" :value="value"
            class="button button--secondary" :aria-pressed="layer === value" @click="layer = value">{{ label }}</button>
        </div>
        <p v-if="!selected.length" class="inline-notice">{{ members.length > selectionLimit ? t('map.chooseScope') : t('chat.selectAtLeastOne') }}</p>
        <p v-else-if="loading" role="status">{{ t('map.loading') }}</p>
        <p v-else-if="error" class="error-banner" role="alert">
          {{ error }} <button class="text-button" @click="revision++">{{ t('common.tryAgain') }}</button>
        </p>
        <p v-else-if="availability" class="inline-notice" role="status">
          {{ t(availability) }} <button class="text-button" @click="revision++">{{ t('common.refresh') }}</button>
        </p>
        <MermaidDiagram v-else-if="diagram?.nodes.length" :diagram="diagram" explore />
        <p v-else class="inline-notice" role="status">{{ t('map.empty') }}</p>
      </div>
    </div>
  </section>
</template>

<style scoped>
.landscape h1 { margin: 0 0 1.5rem; }
.landscape-layout { display: grid; grid-template-columns: minmax(13rem, 17rem) minmax(0, 1fr); gap: 1.5rem; align-items: start; }
.map-filters, .map-panel { background: var(--panel); border: 1.5px solid var(--line-frame); border-radius: var(--radius); padding: 1.15rem; }
.map-filters { display: grid; gap: 1.05rem; }
.map-filters > label { display: grid; gap: .4rem; font-family: var(--font-mono); font-size: .72rem; font-weight: 600; letter-spacing: .07em; text-transform: uppercase; color: var(--text-muted); }
.map-search { margin-top: .45rem; }
.map-filters select, .map-search { min-width: 0; width: 100%; padding: .5rem .6rem; border: 1px solid var(--line-strong); border-radius: var(--radius-sm); background: var(--bg-raised); color: var(--text); font-family: var(--font-sans); font-size: .88rem; }
.map-filters fieldset { border: 0; margin: 0; padding: 0; min-width: 0; }
.map-filters legend { font-family: var(--font-mono); font-size: .72rem; font-weight: 600; letter-spacing: .07em; text-transform: uppercase; color: var(--text-muted); padding: 0; }
.scope-actions, .map-layers { display: flex; flex-wrap: wrap; gap: .45rem; margin: .5rem 0; }
.scope-list { display: grid; gap: .38rem; max-height: 16rem; overflow: auto; }
.scope-list label { display: flex; align-items: baseline; gap: .45rem; overflow-wrap: anywhere; font-size: .88rem; cursor: pointer; }
.scope-list input { width: auto; flex: none; accent-color: var(--accent); }
.map-filters small { color: var(--text-muted); font-size: .78rem; line-height: 1.45; }
.map-layers { margin: 0 0 1rem; }
.map-layers [aria-pressed=true] { border-color: var(--ink); background: var(--ink); color: var(--ink-inv); }
.map-layers [aria-pressed=true]:hover { border-color: var(--accent); background: var(--accent); color: var(--accent-ink); }
.map-filters__mobile-toggle { display: none; }
@media (max-width: 760px) {
  .landscape-layout { grid-template-columns: minmax(0, 1fr); }
  .map-filters__mobile-toggle {
    display: flex; align-items: center; justify-content: space-between; width: 100%;
    padding: .35rem .25rem; border: 0; background: transparent; color: var(--text);
    font-family: var(--font-mono); font-size: .78rem; font-weight: 600; letter-spacing: .06em;
    text-transform: uppercase; cursor: pointer;
  }
  .map-filters:not(.map-filters--mobile-open) > :not(.map-filters__mobile-toggle) { display: none; }
  .map-layers { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
