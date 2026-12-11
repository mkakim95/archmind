<script setup lang="ts">
import { onUnmounted, ref, useId } from 'vue'
import { ApiClientError } from '@/api/http'
import { getImpactPaths, type ImpactPath, type ImpactService } from '@/api/impact'
import { useI18n } from '@/i18n'
import { impactRole, impactRoles } from '@/lib/impactLabels'
import ImpactSources from './ImpactSources.vue'

const props = defineProps<{ resourceId: string; revision: string; service: ImpactService; stale: boolean }>()
const emit = defineEmits<{ stale: [] }>()
const { t } = useI18n()
const detailId = useId()
const expanded = ref(false)
const paths = ref<ImpactPath[]>([])
const cursor = ref<string | null>(null)
const loaded = ref(false)
const busy = ref(false)
const failed = ref(false)
const truncated = ref(false)
const request = new AbortController()
onUnmounted(() => request.abort())

async function load() {
  if (busy.value || props.stale) return
  busy.value = true
  failed.value = false
  try {
    const result = await getImpactPaths(props.resourceId, props.service.serviceId, props.revision, cursor.value, request.signal)
    if (request.signal.aborted || props.stale) return
    paths.value.push(...result.paths)
    cursor.value = result.nextCursor
    truncated.value = result.truncated
    loaded.value = true
  } catch (error) {
    if (request.signal.aborted) return
    if (error instanceof ApiClientError && error.status === 409) emit('stale')
    else failed.value = true
  } finally {
    busy.value = false
  }
}

function toggle() {
  expanded.value = !expanded.value
  if (expanded.value && !loaded.value) void load()
}
</script>

<template>
  <li class="fact-card impact-row">
    <button type="button" class="impact-toggle" :aria-expanded="expanded" :aria-controls="detailId"
            :disabled="stale && !expanded" @click="toggle">
      <span aria-hidden="true">{{ expanded ? '▾' : '▸' }}</span>
      <strong>{{ service.serviceName }}</strong>
      <span class="impact-role">{{ impactRoles(service.roles) }}</span>
      <span class="impact-scope">{{ t(service.direct ? 'impact.direct' : 'impact.transitive') }}</span>
      <span class="status-badge" :class="service.status === 'CONFIRMED' ? 'status-badge--success' : 'status-badge--warning'">
        {{ t(service.status === 'CONFIRMED' ? 'impact.confirmed' : 'impact.candidate') }}
      </span>
    </button>
    <section v-if="expanded" :id="detailId" class="impact-paths" :aria-label="t('impact.paths')">
      <article v-for="(path, index) in paths" :key="index" class="impact-path">
        <h3>{{ t('impact.path', { number: index + 1 }) }}
          <span>{{ t(path.status === 'CONFIRMED' ? 'impact.confirmed' : 'impact.candidate') }}</span>
        </h3>
        <ol>
          <li v-for="(step, i) in path.steps" :key="i">
            <p v-if="step.gapBefore" class="impact-gap">
              {{ t('impact.gap', { service: step.serviceName,
                from: path.steps[i - 1]?.resourceName ?? '', to: step.resourceName }) }}
            </p>
            <strong>{{ step.serviceName }}</strong> · {{ impactRole(step.interactionType) }} ·
            <code>{{ step.resourceName }}</code>
            <ImpactSources :evidence="step.evidence" />
          </li>
        </ol>
      </article>
      <p v-if="busy" role="status">{{ t('impact.loadingPaths') }}</p>
      <p v-if="truncated" class="inline-notice" role="status">{{ t('impact.pathsIncomplete') }}</p>
      <p v-if="failed" role="alert">{{ t('impact.pathsError') }}</p>
      <p v-if="loaded && !paths.length && !cursor && !truncated">{{ t('impact.noPaths') }}</p>
      <button v-if="failed || cursor" class="button button--secondary" :disabled="busy || stale" @click="load">
        {{ t(failed ? 'common.tryAgain' : 'impact.morePaths') }}
      </button>
    </section>
  </li>
</template>

<style scoped>
.impact-row { gap: 0; padding: 0; }
.impact-toggle { display: flex; flex-wrap: wrap; align-items: center; gap: .65rem; width: 100%;
  padding: .9rem 1rem; border: 0; background: transparent; color: var(--text); text-align: start; cursor: pointer; }
.impact-toggle:hover { background: var(--panel-soft); }
.impact-role, .impact-scope { color: var(--text-muted); font-size: .82rem; }
.impact-scope { margin-inline-start: auto; }
.impact-paths { border-top: 1px solid var(--line); padding: 0 1rem .9rem; }
.impact-path h3 { font-size: .92rem; margin-bottom: .45rem; }
.impact-path h3 span { margin-inline-start: .5rem; color: var(--text-muted); font-weight: normal; }
.impact-path ol { padding-inline-start: 1.4rem; }
.impact-path li { padding-block: .2rem; }
.impact-gap { padding: .5rem .7rem; border-inline-start: 3px solid var(--warning-border);
  color: var(--warning); background: var(--warning-bg); font-size: .85rem; }
</style>
