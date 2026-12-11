<script setup lang="ts">
import { ref, watch } from 'vue'
import { ApiClientError } from '@/api/http'
import { getImpact, type ImpactResult } from '@/api/impact'
import ImpactServiceRow from '@/components/ImpactServiceRow.vue'
import ImpactSources from '@/components/ImpactSources.vue'
import { useI18n } from '@/i18n'
import { impactReason, resourceKind } from '@/lib/impactLabels'

const props = defineProps<{ id: string }>()
const { t } = useI18n()
const result = ref<ImpactResult | null>(null)
const busy = ref(false)
const failed = ref(false)
const missing = ref(false)
const stale = ref(false)
const reload = ref(0)
let request: AbortController

watch([() => props.id, reload], ([id], _, cleanup) => {
  request = new AbortController()
  const controller = request
  cleanup(() => controller.abort())
  result.value = null
  missing.value = false
  stale.value = false
  void load(id, null, controller.signal)
}, { immediate: true })

async function load(id: string, cursor: string | null, signal: AbortSignal) {
  busy.value = true
  failed.value = false
  try {
    const page = await getImpact(id, cursor, signal)
    if (signal.aborted || stale.value) return
    if (result.value && cursor) {
      if (page.revision !== result.value.revision) {
        stale.value = true
        return
      }
      result.value.services.push(...page.services)
      result.value.complete = page.complete
      result.value.nextCursor = page.nextCursor
    } else {
      result.value = page
    }
  } catch (error) {
    if (signal.aborted) return
    if (error instanceof ApiClientError && error.status === 409) stale.value = true
    else if (error instanceof ApiClientError && error.status === 404) missing.value = true
    else failed.value = true
  } finally {
    if (!signal.aborted) busy.value = false
  }
}

function more() {
  if (result.value?.nextCursor && !busy.value && !stale.value) {
    void load(props.id, result.value.nextCursor, request.signal)
  }
}
</script>

<template>
  <section class="page-section impact-page" aria-labelledby="impact-title">
    <header class="impact-heading">
      <h1 id="impact-title">{{ t('impact.title') }}</h1>
      <template v-if="result">
        <p class="impact-resource"><span class="count-pill">{{ resourceKind(result.resource.kind) }}</span>
          <strong>{{ result.resource.displayName }}</strong>
        </p>
        <p class="impact-namespace">{{ t('impact.namespace') }} · <code>{{ result.resource.namespaceKey }}</code></p>
      </template>
    </header>
    <p v-if="stale" class="inline-notice" role="alert">
      {{ t('impact.stale') }} <button class="button button--secondary" @click="reload++">{{ t('impact.refresh') }}</button>
    </p>
    <p v-if="failed" class="inline-notice inline-notice--error" role="alert">
      {{ t('impact.loadError') }} <button class="button button--secondary" @click="result ? more() : reload++">{{ t('common.tryAgain') }}</button>
    </p>
    <p v-if="missing" class="empty-panel">{{ t('impact.missing') }}</p>
    <p v-if="busy" role="status">{{ t('impact.loading') }}</p>
    <template v-if="result">
      <section class="impact-coverage">
        <h2>{{ t('impact.coverage', { ready: result.coverage.ready, total: result.coverage.total }) }}</h2>
        <details v-if="result.coverage.skipped.length">
          <summary>{{ t('impact.skipped', { count: result.coverage.skipped.length }) }}</summary>
          <ul>
            <li v-for="skip in result.coverage.skipped" :key="skip.serviceId">
              <strong>{{ skip.serviceName }}</strong> · {{ impactReason(skip.reason) }}
            </li>
          </ul>
        </details>
      </section>
      <section aria-labelledby="impact-services">
        <h2 id="impact-services">{{ t('impact.services') }}</h2>
        <p v-if="!result.complete" class="inline-notice" role="status">{{ t('impact.incomplete') }}</p>
        <p v-if="!result.coverage.ready" class="empty-panel">{{ t('impact.noCoverage') }}</p>
        <p v-else-if="!result.services.length && result.complete" class="empty-panel">
          {{ t(result.coverage.ready === 1 ? 'impact.emptyOne' : 'impact.empty', { count: result.coverage.ready }) }}
        </p>
        <ul v-else-if="result.services.length" class="fact-list">
          <ImpactServiceRow v-for="service in result.services" :key="`${id}:${result.revision}:${service.serviceId}`"
                            :resource-id="id" :revision="result.revision" :service="service"
                            :stale="stale" @stale="stale = true" />
        </ul>
        <button v-if="result.nextCursor && !failed" class="button button--secondary impact-more"
                :disabled="busy || stale" @click="more">{{ t('impact.moreServices') }}</button>
      </section>
      <section v-if="result.matches.length" class="impact-matches" aria-labelledby="impact-matches">
        <h2 id="impact-matches">{{ t('impact.matches') }}</h2>
        <p>{{ t('impact.matchesHint') }}</p>
        <ul class="fact-list">
          <li v-for="match in result.matches" :key="match.serviceId" class="fact-card">
            <strong>{{ match.serviceName }}</strong>
            <ImpactSources :evidence="match.evidence" />
          </li>
        </ul>
      </section>
    </template>
  </section>
</template>

<style scoped>
.impact-page { overflow-wrap: anywhere; }
.impact-heading { border-bottom: 1px solid var(--line); padding-bottom: .9rem; }
.impact-heading h1 { margin: 0; font-size: 1.35rem; }
.impact-resource { display: flex; align-items: center; gap: .6rem; margin: .8rem 0 .2rem; }
.impact-namespace, .impact-matches > p { margin: .2rem 0; color: var(--text-muted); font-size: .85rem; }
.impact-page h2 { margin: 1.3rem 0 .5rem; font-size: 1.05rem; }
.impact-coverage details { font-size: .86rem; }
.impact-coverage summary { cursor: pointer; }
.impact-coverage ul { padding-inline-start: 1.3rem; }
.impact-page .fact-list { margin: .75rem 0; }
.impact-more { margin-top: .5rem; }
</style>
