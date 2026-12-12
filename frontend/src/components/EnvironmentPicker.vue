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
      {{ t('env.declared') }}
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
    <small v-if="scope">{{ t('env.revision') }} <code>{{ scope.revision }}</code></small>
    <span v-if="scope && loaded && scope.revision !== selected?.revision" role="status">{{ t('env.stale') }}</span>
    <span v-if="failed" role="alert">{{ t('operations.error') }}</span>
    <button type="button" class="button button--ghost" :disabled="loading" @click="refresh(true)">
      {{ t('common.refresh') }}
    </button>
  </div>
  <template v-if="scoped">
    <p v-if="!scope" role="alert">{{ t('env.invalid') }}</p>
    <EnvironmentView v-else :key="JSON.stringify([scope, reload])" :scope="scope"
      :services="selected?.revision === scope.revision ? selected.services : []"
      @refresh="refresh(true)" />
  </template>
</template>

<style scoped>
.picker, label { display: flex; align-items: center; flex-wrap: wrap; gap: .75rem; }
.picker { padding: .65rem 0; border-bottom: 1px solid var(--line); font-size: .9rem; overflow-wrap: anywhere; }
select { max-width: 100%; background: var(--panel); color: var(--text); padding: .4rem; border: 1px solid var(--line); }
small { color: var(--text-muted); }
</style>
