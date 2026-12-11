<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { listServiceGroups } from '@/api/groups'
import { listScopeNeighbors, type ScopeNeighbor } from '@/api/scope'
import type { CatalogService, ServiceGroup } from '@/api/types'
import { buildCatalogTree } from '@/lib/groups'
import { scopeRows } from '@/lib/scopeTree'
import { useI18n } from '@/i18n'
import ChatScopePresets from './ChatScopePresets.vue'
import StatusBadge from './StatusBadge.vue'

const props = defineProps<{ services: CatalogService[]; limit: number }>()
const selection = defineModel<string[]>({ required: true })
const { t } = useI18n()
const groups = ref<ServiceGroup[]>([])
const groupsFailed = ref(false)
const search = ref('')
const collapsed = ref(new Set<string>())
const overflow = ref(false)
const neighbors = ref<ScopeNeighbor[]>([])
const neighborsFailed = ref(false)
const retry = ref(0)
const byId = computed(() => new Map(props.services.map(s => [s.id, s])))
const selected = computed(() => new Set(selection.value))
const tree = computed(() => buildCatalogTree(groups.value, props.services))
const rows = computed(() => scopeRows(tree.value, search.value, collapsed.value))
const matches = computed(() => rows.value.flatMap(row => row.kind === 'service' ? [row.id] : []))
const suggestions = computed(() => neighbors.value.filter(n => selected.value.has(n.selectedServiceId)
  && byId.value.has(n.serviceId) && !selected.value.has(n.serviceId))
  .sort((a, b) => byId.value.get(a.serviceId)!.name.localeCompare(byId.value.get(b.serviceId)!.name)))

async function loadGroups() {
  groupsFailed.value = false
  try { groups.value = await listServiceGroups() } catch { groupsFailed.value = true }
}
onMounted(loadGroups)

watch([() => [...selection.value], retry], ([ids], _, onCleanup) => {
  neighbors.value = []
  neighborsFailed.value = false
  overflow.value = false
  if (!ids.length || ids.length >= props.limit) return
  const controller = new AbortController()
  const timer = setTimeout(async () => {
    try {
      const result = await listScopeNeighbors(ids, controller.signal)
      if (!controller.signal.aborted) neighbors.value = result
    } catch { if (!controller.signal.aborted) neighborsFailed.value = true }
  }, 150)
  onCleanup(() => { clearTimeout(timer); controller.abort() })
}, { immediate: true })

function replace(ids: string[]) {
  const active = [...new Set(ids)].filter(id => byId.value.has(id))
  if (active.length > props.limit) { overflow.value = true; return false }
  selection.value = active
  return true
}
function toggle(ids: string[]) {
  const members = new Set(ids)
  return replace(ids.every(id => selected.value.has(id)) ? selection.value.filter(id => !members.has(id))
    : [...selection.value, ...ids])
}
function groupChange(ids: string[], event: Event) {
  if (toggle(ids)) return
  const input = event.target as HTMLInputElement
  input.checked = ids.every(id => selection.value.includes(id))
  input.indeterminate = !input.checked && ids.some(id => selection.value.includes(id))
}
function fold(id: string) {
  if (collapsed.value.has(id)) collapsed.value.delete(id)
  else collapsed.value.add(id)
}
</script>

<template>
  <div class="scope-picker">
    <div class="scope-search-field">
      <input v-model="search" type="search" class="scope-search" :aria-label="t('scope.search')" :placeholder="t('scope.search')" />
    </div>
    <div class="selector-actions">
      <button v-if="search.trim()" type="button" class="text-button" :disabled="!matches.some(id => !selected.has(id))"
        @click="replace([...selection, ...matches])">{{ t('scope.addMatches') }}</button>
      <button v-else type="button" class="text-button" @click="replace(props.services.slice(0, limit).map(s => s.id))">
        {{ services.length > limit ? t('scope.first', { count: limit }) : t('chat.selectAll') }}
      </button>
      <button type="button" class="text-button" :disabled="!selection.length" @click="replace([])">{{ t('chat.clear') }}</button>
    </div>
    <p v-if="groupsFailed" role="status">{{ t('scope.groupsError') }}
      <button type="button" class="text-button" @click="loadGroups">{{ t('common.tryAgain') }}</button>
    </p>
    <p v-if="overflow" class="scope-notice" role="status">{{ t('scope.overflow', { count: limit }) }}</p>
    <fieldset class="service-options">
      <legend class="sr-only">{{ t('chat.servicesLegend') }}</legend>
      <template v-for="row in rows" :key="row.kind + row.id">
        <div v-if="row.kind === 'group'" class="scope-group" :style="{ '--depth': Math.min(row.depth, 4) }">
          <button v-if="!search.trim()" type="button" class="text-button scope-fold"
            :aria-label="(collapsed.has(row.id) ? t('groups.expand') : t('groups.collapse')) + ' ' + row.name"
            :aria-expanded="!collapsed.has(row.id)" @click="fold(row.id)"><span aria-hidden="true" class="scope-chevron"></span></button>
          <label>
            <input type="checkbox" :data-group="row.id" :checked="row.ids.every(id => selected.has(id))"
              :indeterminate="row.ids.some(id => selected.has(id)) && !row.ids.every(id => selected.has(id))"
              @change="groupChange(row.ids, $event)" />
            <span>{{ row.name }}</span>
            <small>{{ row.ids.length }}</small>
          </label>
        </div>
        <label v-else class="service-option" :style="{ '--depth': Math.min(row.depth, 4) }"
          :class="{ 'service-option--disabled': selection.length >= limit && !selected.has(row.id) }">
          <input type="checkbox" :value="row.id" :checked="selected.has(row.id)"
            :disabled="selection.length >= limit && !selected.has(row.id)" @change="toggle([row.id])" />
          <span class="service-option__copy">
            <strong :title="row.service.name">{{ row.service.name }}</strong>
            <span class="service-option__meta">
              <small v-if="row.service.indexedBranch" :title="row.service.indexedBranch">{{ row.service.indexedBranch }}</small>
              <StatusBadge :status="row.service.lastIndexingStatus" />
            </span>
          </span>
        </label>
      </template>
      <p v-if="!rows.length">{{ t('scope.noMatches') }}</p>
    </fieldset>
    <section v-if="suggestions.length || neighborsFailed" class="scope-related">
      <strong v-if="suggestions.length">{{ t('scope.related') }}</strong>
      <button v-for="n in suggestions" :key="n.serviceId" type="button" class="text-button scope-neighbor"
        @click="toggle([n.serviceId])">
        + {{ byId.get(n.serviceId)?.name }}
        <small>{{ t('scope.via', { service: byId.get(n.selectedServiceId)?.name ?? '', resource: n.resourceName }) }}</small>
      </button>
      <p v-if="neighborsFailed" role="status">{{ t('scope.neighborsError') }}
        <button type="button" class="text-button" @click="retry++">{{ t('common.tryAgain') }}</button>
      </p>
    </section>
    <ChatScopePresets :selection="selection" @apply="replace" />

  </div>
</template>
