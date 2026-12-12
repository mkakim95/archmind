<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import {
  askDestinations, environmentGraph, recoverTurn, sameScope,
  type Environment, type EnvironmentPage, type Scope,
} from '@/api/environments'
import HttpJourney from '@/components/HttpJourney.vue'
import { ApiClientError } from '@/api/http'
import { environmentDiagram } from '@/lib/environmentDiagram'
import { useI18n } from '@/i18n'

const props = defineProps<{ scope: Scope, services: Environment['services'] }>()
defineEmits<{ refresh: [] }>()
const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const page = ref<EnvironmentPage>()
const stale = ref(false)
const loading = ref(false)
const failed = ref(false)
const unsupported = ref(false)
const search = ref('')
const service = ref('')
const endpoint = ref('')
const chat = computed(() => route.name === 'chat' || route.path === '/chat')
const catalog = computed(() => route.path === '/services')
const dependency = computed(() => route.name === 'service-dependencies' ? String(route.params.id) : '')
const parameter = (key: string) => typeof route.query[key] === 'string' ? route.query[key] : ''
const destination = computed(() => parameter('destination'))
const serviceName = (id: string) => props.services.find(item => item.id === id)?.name ?? id
const dependencies = (id: string) => ({
  path: '/services/' + encodeURIComponent(id) + '/dependencies', query: { ...props.scope },
})
const graph = (filters: Record<string, string> = {}) => ({
  path: '/map', query: { ...props.scope, ...filters },
})

let sequence = 0
let sessionId: string | undefined
let displayedTurn: string | undefined
onBeforeUnmount(() => { sequence++ })

async function load(ask = false, question = 'DESTINATIONS') {
  const current = ++sequence
  const turn = parameter('turn')
  search.value = parameter('q')
  if (!ask && !parameter('cursor')) page.value = undefined
  failed.value = unsupported.value = stale.value = loading.value = false
  if (!chat.value || (!ask && !turn)) {
    displayedTurn = sessionId = undefined
  }
  if (catalog.value || (chat.value && !ask && !turn)) return
  loading.value = true
  try {
    const scope = props.scope
    const answer = chat.value
      ? ask ? await askDestinations(scope, service.value, sessionId, question) : await recoverTurn(scope, turn)
      : undefined
    const result = answer ? answer.page : await environmentGraph(scope, dependency.value, {
      cursor: parameter('cursor'), q: search.value, destination: destination.value,
    })
    if (current !== sequence) return
    if (!sameScope(result, scope)) {
      stale.value = true
      return
    }
    page.value = result
    if (answer) {
      displayedTurn = answer.turnId
      sessionId = answer.sessionId
      if (ask) await router.push({ path: '/chat', query: { ...scope, turn: answer.turnId } })
    }
  } catch (error) {
    if (current !== sequence) return
    stale.value = error instanceof ApiClientError && error.status === 409
    unsupported.value = chat.value && error instanceof ApiClientError && error.status === 422
    failed.value = !stale.value
  } finally {
    if (current === sequence) loading.value = false
  }
}

watch(() => route.fullPath, () => {
  if (chat.value && displayedTurn && displayedTurn === parameter('turn')) {
    loading.value = false
    sequence++
    return
  }
  void load()
}, { immediate: true })

function exportDiagram(result: EnvironmentPage) {
  const diagram = environmentDiagram(result, t('env.declared'), serviceName)
  const link = document.createElement('a')
  link.href = URL.createObjectURL(new Blob([diagram], { type: 'text/vnd.graphviz' }))
  link.download = result.environment + '-' + result.revision + '.dot'
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}
</script>

<template>
  <section class="page-section declared">
    <h1>{{ chat ? t('app.chat') : catalog ? t('app.services') : dependency ? t('details.dependenciesTitle')
      : destination ? t('impact.title') : t('map.nav') }}
      <small v-if="destination || dependency">{{ destination.startsWith('service:') ? serviceName(destination.slice(8)) : destination || serviceName(dependency) }}</small>
    </h1>
    <p>{{ t('env.note') }}</p>
    <form class="row" role="search" @submit.prevent="router.push(graph(search ? { q: search } : {}))">
      <input v-model.trim="search" type="search" maxlength="256" :aria-label="t('env.filter')" :placeholder="t('env.filter')">
      <button class="button button--secondary">{{ t('facts.search') }}</button>
    </form>
    <ul v-if="catalog">
      <li v-for="item in services" :key="item.id">
        <RouterLink :to="dependencies(item.id)">{{ item.name }} · {{ t('details.dependenciesTitle') }}</RouterLink>
      </li>
    </ul>
    <form v-else-if="chat" class="row" @submit.prevent="load(true)">
      <select v-model="service" :aria-label="t('facts.service')" required>
        <option disabled value="">{{ t('facts.service') }}</option>
        <option v-for="item in services" :key="item.id" :value="item.id">{{ item.name }}</option>
      </select>
      <button class="button button--primary" :disabled="!service || loading || stale">{{ t('env.question') }}</button>
      <input v-model.trim="endpoint" maxlength="256" :aria-label="t('env.endpoint')" :placeholder="t('env.endpoint')">
      <button type="button" class="button button--secondary" :disabled="!service || loading || stale"
        @click="load(true, ('HTTP_CALLERS ' + endpoint).trim())">{{ t('env.callers') }}</button>
    </form>
    <p v-if="loading" role="status">{{ t('facts.loading') }}</p>
    <div v-if="stale || failed" role="alert">
      {{ stale ? t('env.stale') : unsupported ? t('env.unsupported') : t('facts.error') }}
      <strong v-if="page">{{ t('env.previous') }}</strong>
      <button class="button button--secondary" @click="$emit('refresh')">{{ t('common.refresh') }}</button>
    </div>
    <template v-if="page">
      <div class="row">
        <code>{{ page.environment }} · {{ page.revision }}</code>
        <button v-if="!stale && !failed && !loading" class="button button--secondary"
          @click="exportDiagram(page)">{{ t('env.export') }}</button>
      </div>
      <details v-if="page.inputs.length">
        <summary>{{ t('env.inputs') }}</summary>
        <p v-for="input in page.inputs" :key="input.branchId">
          {{ input.repositoryId }} · {{ input.branchId }} · {{ input.commitSha }} ·
          {{ t('operations.generation', { value: input.generation }) }}
        </p>
      </details>
      <aside v-if="page.coverage.length">
        <strong>{{ t('env.coverage') }}</strong>
        <p v-for="(gap, i) in page.coverage" :key="i">{{ serviceName(gap.serviceId) }} · {{ gap.reason }}</p>
      </aside>
      <article v-for="(journey, index) in page.journeys" :key="'journey-' + index">
        <HttpJourney :journey="journey" />
        <RouterLink v-if="journey.confirmed && journey.steps.length && journey.endpoint && journey.endpoint.length <= 256"
          :to="graph({ destination: 'service:' + journey.steps.at(-1)?.serviceId,
            q: journey.endpoint })">{{ t('env.callers') }}</RouterLink>
      </article>
      <p v-if="!page.edges.length && !page.journeys?.length">{{ t('facts.empty') }}</p>
      <article v-for="(edge, index) in page.edges" :key="index">
        <div class="row">
          <RouterLink :to="dependencies(edge.serviceId)">{{ serviceName(edge.serviceId) }}</RouterLink>
          <code>{{ edge.property }}</code> →
          <strong>{{ edge.destination }}</strong>
          <RouterLink :to="graph({ destination: edge.destination })">{{ t('impact.title') }}</RouterLink>
        </div>
        <ol>
          <li v-for="(origin, i) in edge.origins" :key="i">
            <a v-if="origin.url && /^https?:\/\//i.test(origin.url)" :href="origin.url" target="_blank" rel="noopener noreferrer">
              {{ origin.path }}:{{ origin.startLine }}–{{ origin.endLine }}
            </a>
            <span v-else>{{ origin.path }}:{{ origin.startLine }}–{{ origin.endLine }}</span>
            <small> · {{ origin.repositoryId }} @ {{ origin.commitSha }} · {{ origin.analyzerName }} {{ origin.analyzerVersion }}</small>
          </li>
        </ol>
      </article>
      <div v-if="!stale && !failed && !loading" class="row">
        <RouterLink v-if="route.query.cursor" :to="{ query: { ...route.query, cursor: undefined } }">{{ t('facts.first') }}</RouterLink>
        <RouterLink v-if="page.nextCursor && !chat" :to="{ query: { ...route.query, cursor: page.nextCursor } }">{{ t('facts.next') }}</RouterLink>
      </div>
    </template>
  </section>
</template>

<style scoped>
.declared { overflow-wrap: anywhere; }
.row { display: flex; align-items: center; flex-wrap: wrap; gap: .8rem; margin: 1rem 0; }
input, select { max-width: 100%; padding: .55rem; border: 1px solid var(--line); color: var(--text); background: var(--panel); }
input { width: 26rem; }
article { border-top: 1px solid var(--line); }
a { text-decoration: underline; color: var(--accent); }
small { color: var(--text-muted); }
aside, [role=alert] { background: var(--warning-bg); color: var(--warning-text); margin: 1rem 0; padding: 1rem; }
summary { cursor: pointer; }
</style>
