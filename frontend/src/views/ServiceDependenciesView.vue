<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import ArchitecturePage from '@/components/ArchitecturePage.vue'
import FactEvidence from '@/components/FactEvidence.vue'
import { useServiceArchitecture } from '@/composables/useServiceArchitecture'
import { useI18n } from '@/i18n'
import { evidenceFor } from '@/lib/architecture'

const { t } = useI18n()
const route = useRoute()
const serviceId = computed(() => String(route.params.id ?? ''))
const { service, diagram, inventory, projectionMessage, loading, error, notice } =
  useServiceArchitecture(serviceId)
const dependencies = computed(() => inventory.value.dependencies)
/**
 * Dependencies are the one section an unavailable projection withholds, so this is the page
 * that has to say so. An empty list here means "not known yet", never "none".
 */
const pageNotice = computed(() => projectionMessage.value || notice.value)
</script>

<template>
  <ArchitecturePage
    :service-id="serviceId"
    :service-name="service?.name ?? ''"
    icon="↗"
    :title="t('details.dependenciesTitle')"
    :description="t('details.dependenciesDescription')"
    :count="dependencies.length"
    :loading="loading"
    :error="error"
    :notice="pageNotice"
    :empty="!projectionMessage && !dependencies.length"
  >
    <ul class="fact-list">
      <li v-for="dependency in dependencies" :key="dependency.id" class="fact-card">
        <div class="fact-card__headline">
          <span class="relation-action">{{ t('architecture.calls') }}</span>
          <code class="fact-card__title">{{ dependency.target }}</code>
        </div>
        <dl v-if="dependency.callers.length" class="fact-card__details">
          <dt>{{ t('architecture.callers') }}</dt>
          <dd>
            <code v-for="caller in dependency.callers" :key="caller">{{ caller }}</code>
          </dd>
        </dl>
        <FactEvidence :evidence="evidenceFor(diagram, dependency.evidenceIds)" />
      </li>
    </ul>
  </ArchitecturePage>
</template>
