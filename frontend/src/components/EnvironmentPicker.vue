<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { listEnvironments, type Environment } from '@/api/environments'
import { useI18n } from '@/i18n'
import EnvironmentView from '@/views/EnvironmentView.vue'

const props = defineProps<{ scoped: boolean }>()
const route = useRoute()
const router = useRouter()
const { t } = useI18n()
const options = ref<Environment[]>([])
const loading = ref(false)
const failed = ref(false)
const loaded = ref(false)
const reload = ref(0)
const selected = computed(() => options.value.find(item => item.environment === route.query?.environment))
const scope = computed(() => {
  const { environment, revision } = route.query ?? {}
  if (typeof environment !== 'string' || !environment || typeof revision !== 'string' || !revision) return
  if (['.', '..'].includes(environment)) return
  return { environment, revision }
})

function choose(key: string, keepFilters = false) {
  const option = options.value.find(item => item.environment === key)
  if (key && !option?.revision) return
  const { q, destination } = route.query
  const filters = keepFilters && route.path === '/map' ? { q, destination } : {}
  const query = option ? { environment: key, revision: option.revision, ...filters } : {}
  let path = '/map'
  if (route.path.startsWith('/chat')) path = '/chat'
  if (route.path === '/services' || route.name === 'service-dependencies') path = route.path
  return router.push({ path, query })
}

async function refresh(update: boolean) {
  if (loading.value) return
  const previous = route.fullPath
  failed.value = false
  loading.value = true
  try {
    options.value = await listEnvironments()
    loaded.value = true
    if (update && props.scoped && route.fullPath === previous && selected.value?.revision) {
      await choose(selected.value.environment, true)
      if (route.fullPath === previous) reload.value++
    }
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}
void refresh(false)
</script>

<template>
  <div class="picker">
    <label>
      <span :class="{ 'picker-label--default': !scoped }">{{ t('env.declared') }}</span>
      <select name="environment" :value="scoped ? scope?.environment ?? '?' : ''"
        @change="choose(($event.target as HTMLSelectElement).value)">
        <option value="">{{ t('env.default') }}</option>
        <option v-if="scoped && !selected" disabled :value="scope?.environment ?? '?'">
          {{ scope?.environment ?? t('env.invalid') }}
        </option>
        <option v-for="item in options" :key="item.environment" :value="item.environment"
          :disabled="!item.revision || item.status === 'PENDING'">
          {{ item.environment }} · {{ t(`env.${item.status}`) }}
        </option>
      </select>
    </label>
    <button type="button" :disabled="loading" :aria-busy="loading"
      :aria-label="t('env.refresh')" :title="t('env.refresh')" @click="refresh(true)">
      <svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor"
        stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path d="M20 5v6h-6M4 19v-6h6M4.5 9a8 8 0 0 1 15.3 1M19.5 15a8 8 0 0 1-15.3-1"/>
      </svg>
    </button>
    <small v-if="scope">{{ t('env.revision') }} <code>{{ scope.revision }}</code></small>
    <span v-if="scope && loaded && scope.revision !== selected?.revision" role="status">{{ t('env.stale') }}</span>
    <span v-if="failed" role="alert">{{ t('env.loadError') }}</span>
  </div>
  <template v-if="scoped">
    <p v-if="!scope" role="alert">{{ t('env.invalid') }}</p>
    <EnvironmentView v-else :key="JSON.stringify([scope, reload])" :scope="scope"
      :services="selected?.revision === scope.revision ? selected.services : []"
      @refresh="refresh(true)" />
  </template>
</template>

<style scoped>
.picker, label { display: flex; align-items: center; gap: .55rem; min-width: 0; }
.picker {
  padding: .6rem 0; flex-wrap: wrap; border-bottom: 1px solid var(--line);
  color: var(--text-muted); font-size: .84rem; overflow-wrap: anywhere;
}
label { max-width: calc(100% - 3rem); }
select, button {
  min-height: 2.2rem; border: 1px solid var(--line); border-radius: var(--radius);
  background: var(--panel); color: var(--text); cursor: pointer;
  transition: border-color var(--transition), background var(--transition), color var(--transition);
}
select { min-width: 0; max-width: min(30rem, 50vw); padding: .35rem .55rem; text-overflow: ellipsis; }
select:hover, button:hover { border-color: var(--accent-border); }
button { display: grid; place-items: center; width: 2.2rem; }
button:hover { background: var(--accent-soft); color: var(--accent); }
button:disabled { cursor: progress; color: var(--text-muted); }
[role=alert] { color: var(--danger-text); }
[role=status] { color: var(--warning-text); }
small { font-size: .8rem; }
@media (prefers-reduced-motion: no-preference) {
  button:disabled svg { animation: refresh .9s linear infinite; }
}
@keyframes refresh { to { transform: rotate(360deg); } }
@media (max-width: 760px) {
  .picker { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: end; }
  label { flex-direction: column; gap: .35rem; align-items: start; max-width: none; }
  .picker-label--default { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  small, .picker > span { grid-column: 1 / -1; }
  select, button { min-height: 2.45rem; }
  select { width: 100%; max-width: 100%; font-size: 1rem; }
  button { width: 2.45rem; }
}
@media (max-width: 359px) {
  select { font-size: .87rem; padding-inline: .35rem; }
}
</style>
