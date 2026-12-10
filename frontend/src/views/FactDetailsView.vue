<script setup lang="ts">
import { ref, watch } from 'vue'
import { getFact, type IndexedFact } from '@/api/facts'
import { ApiClientError } from '@/api/http'
import FactSourceLink from '@/components/FactSourceLink.vue'
import { useI18n } from '@/i18n'
import { factLabel } from '@/lib/factLabels'

const props = defineProps<{ id: string }>()
const { t } = useI18n()
const fact = ref<IndexedFact | null>(null)
const state = ref<'loading' | 'missing' | 'error' | 'ready'>('loading')
const retry = ref(0)
watch([() => props.id, retry], async ([id], _, cleanup) => {
  const controller = new AbortController()
  cleanup(() => controller.abort())
  state.value = 'loading'
  fact.value = null
  try {
    const result = await getFact(id, controller.signal)
    if (!controller.signal.aborted) {
      fact.value = result
      state.value = 'ready'
    }
  } catch (error) {
    if (!controller.signal.aborted) state.value = error instanceof ApiClientError && error.status === 404 ? 'missing' : 'error'
  }
}, { immediate: true })
</script>

<template>
  <section class="fact-detail">
    <p v-if="state === 'loading'" role="status">{{ t('facts.loading') }}</p>
    <p v-else-if="state === 'missing'">{{ t('facts.missing') }}</p>
    <p v-else-if="state === 'error'" role="alert">{{ t('facts.error') }}
      <button type="button" @click="retry++">{{ t('common.tryAgain') }}</button>
    </p>
    <article v-if="fact" class="fact-card">
      <div class="eyebrow">{{ factLabel(fact.kind) }} · <RouterLink :to="`/services/${fact.serviceId}`">{{ fact.serviceName }}</RouterLink></div>
      <h1>{{ fact.name }}</h1>
      <FactSourceLink :source="fact.source" />
      <template v-if="fact.usages.length">
        <h2>{{ t('facts.usages') }}</h2>
        <ul class="fact-list">
          <li v-for="usage in fact.usages" :key="usage.role">
            <strong>{{ factLabel(usage.role) }}</strong> · <code>{{ usage.symbol }}</code>
            <div><FactSourceLink :source="usage.source" /></div>
          </li>
        </ul>
      </template>
    </article>
  </section>
</template>

<style scoped>
.fact-detail { max-width: 56rem; padding: 1.5rem; margin: auto; overflow-wrap: anywhere; }
.fact-detail h1 { margin: .5rem 0; }
.fact-detail h2 { font-size: 1rem; margin-top: 1.5rem; }
</style>
