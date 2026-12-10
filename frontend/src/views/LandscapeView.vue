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
watch(members, items => { selectedIds.value = items.map(item => item.id) }, { flush: 'sync' })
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
  if (!serviceIds.length || serviceIds.length > 50) return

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
      <aside class="map-filters">
        <label>{{ t('map.group') }}
          <select v-model="groupId" name="group">
            <option value="">{{ t('map.allGroups') }}</option>
            <option v-for="group in groups" :key="group.id" :value="group.id">{{ group.path }}</option>
          </select>
        </label>
        <fieldset>
          <legend>{{ t('map.scope') }} · {{ selected.length }}</legend>
          <div class="scope-actions">
            <button class="text-button" @click="selectedIds = members.map(item => item.id)">{{ t('chat.selectAll') }}</button>
            <button class="text-button" @click="selectedIds = []">{{ t('chat.clear') }}</button>
          </div>
          <div class="scope-list">
            <label v-for="item in members" :key="item.id">
              <input v-model="selectedIds" type="checkbox" :value="item.id"> {{ item.name }}
            </label>
            <span v-if="!members.length">{{ t('chat.noActiveServices') }}</span>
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
        <p v-if="!selected.length" class="inline-notice">{{ t('chat.selectAtLeastOne') }}</p>
        <p v-else-if="selected.length > 50" class="inline-notice">{{ t('map.limit') }}</p>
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
.landscape-layout { display: grid; grid-template-columns: minmax(12rem, 16rem) minmax(0, 1fr); gap: 1.25rem; align-items: start; }
.map-filters, .map-panel { background: var(--panel); border: 1px solid var(--line); border-radius: var(--radius); padding: 1rem; }
.map-filters { display: grid; gap: 1rem; }
.map-filters > label { display: grid; gap: .4rem; font-weight: 600; }
.map-filters select { min-width: 0; width: 100%; }
.map-filters fieldset { border: 0; margin: 0; padding: 0; min-width: 0; }
.map-filters legend { font-weight: 600; padding: 0; }
.scope-actions, .map-layers { display: flex; flex-wrap: wrap; gap: .5rem; margin: .5rem 0; }
.scope-list { display: grid; gap: .4rem; max-height: 16rem; overflow: auto; }
.scope-list label { display: flex; align-items: baseline; gap: .4rem; overflow-wrap: anywhere; }
.scope-list input { width: auto; flex: none; }
.map-filters small { color: var(--text-muted); }
.map-layers { margin: 0 0 1rem; }
.map-layers [aria-pressed=true] { background: var(--accent); color: var(--accent-ink); }
@media (max-width: 760px) { .landscape-layout { grid-template-columns: minmax(0, 1fr); } }
</style>
