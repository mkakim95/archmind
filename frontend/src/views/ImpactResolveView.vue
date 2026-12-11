<script setup lang="ts">
import { ref, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { resolveImpact, type ImpactResource } from '@/api/impact'
import { useI18n } from '@/i18n'
import { impactReason } from '@/lib/impactLabels'

const props = defineProps<{ serviceId: string; factIds: string[] }>()
const { t } = useI18n()
const router = useRouter()
const resources = ref<ImpactResource[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const reason = ref<string | null>(null)
const reload = ref(0)

watch([() => props.serviceId, () => props.factIds, reload], async ([serviceId, factIds], _, cleanup) => {
  const request = new AbortController()
  cleanup(() => request.abort())
  resources.value = []
  reason.value = null
  state.value = 'loading'
  try {
    if (factIds.length) {
      const result = await resolveImpact(serviceId, factIds, request.signal)
      if (request.signal.aborted) return
      const [only] = result.resources
      if (only && result.resources.length === 1) {
        await router.replace({ name: 'resource-impact', params: { id: only.id } })
        return
      }
      resources.value = result.resources
      reason.value = result.reason ?? null
    }
    state.value = 'ready'
  } catch {
    if (!request.signal.aborted) state.value = 'error'
  }
}, { immediate: true })
</script>

<template>
  <section class="page-section">
    <RouterLink class="back-link" :to="`/services/${serviceId}`">← {{ t('architecture.service') }}</RouterLink>
    <h1>{{ t('impact.title') }}</h1>
    <p v-if="state === 'loading'" role="status">{{ t('impact.loading') }}</p>
    <p v-else-if="state === 'error'" class="inline-notice inline-notice--error" role="alert">
      {{ t('impact.loadError') }} <button class="button button--secondary" @click="reload++">{{ t('common.tryAgain') }}</button>
    </p>
    <template v-else-if="resources.length">
      <h2>{{ t('impact.chooseNamespace') }}</h2>
      <ul class="fact-list">
        <li v-for="resource in resources" :key="resource.id">
          <RouterLink class="fact-card" :to="{ name: 'resource-impact', params: { id: resource.id } }">
            <strong>{{ resource.displayName }}</strong>
            <code>{{ resource.namespaceKey }}</code>
          </RouterLink>
        </li>
      </ul>
    </template>
    <p v-else class="empty-panel">{{ impactReason(reason) }}</p>
  </section>
</template>
