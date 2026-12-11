<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import ArchitecturePage from '@/components/ArchitecturePage.vue'
import ImpactAction from '@/components/ImpactAction.vue'
import FactEvidence from '@/components/FactEvidence.vue'
import { useServiceArchitecture } from '@/composables/useServiceArchitecture'
import { useI18n } from '@/i18n'
import { evidenceFor } from '@/lib/architecture'

const { t } = useI18n()
const route = useRoute()
const serviceId = computed(() => String(route.params.id ?? ''))
const { service, diagram, inventory, loading, error, notice } = useServiceArchitecture(serviceId)
const endpoints = computed(() => inventory.value.endpoints)
</script>

<template>
  <ArchitecturePage
    :service-id="serviceId"
    :service-name="service?.name ?? ''"
    icon="API"
    :title="t('details.apisTitle')"
    :description="t('details.apisDescription')"
    :count="endpoints.length"
    :loading="loading"
    :error="error"
    :notice="notice"
    :empty="!endpoints.length"
  >
    <ul class="fact-list">
      <li v-for="endpoint in endpoints" :key="endpoint.id" class="fact-card">
        <div class="fact-card__headline">
          <span
            class="http-method"
            :class="`http-method--${endpoint.method.toLowerCase() || 'unknown'}`"
          >
            {{ endpoint.method || t('architecture.unknownMethod') }}
          </span>
          <code class="fact-card__title">{{ endpoint.path }}</code>
          <ImpactAction :service-id="serviceId" :fact-ids="endpoint.factIds" />
        </div>
        <dl v-if="endpoint.handlers.length" class="fact-card__details">
          <dt>{{ t('architecture.handlers') }}</dt>
          <dd>
            <code v-for="handler in endpoint.handlers" :key="handler">{{ handler }}</code>
          </dd>
        </dl>
        <FactEvidence :evidence="evidenceFor(diagram, endpoint.evidenceIds)" />
      </li>
    </ul>
  </ArchitecturePage>
</template>
