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
const events = computed(() => inventory.value.events)
</script>

<template>
  <ArchitecturePage
    :service-id="serviceId"
    :service-name="service?.name ?? ''"
    icon="K"
    :title="t('details.kafkaTitle')"
    :description="t('details.kafkaDescription')"
    :count="events.length"
    :loading="loading"
    :error="error"
    :notice="notice"
    :empty="!events.length"
  >
    <ul class="fact-list">
      <li v-for="event in events" :key="event.id" class="fact-card">
        <div class="fact-card__headline">
          <span class="relation-action">
            {{ event.direction === 'PRODUCES' ? t('architecture.produces') : t('architecture.consumes') }}
          </span>
          <code class="fact-card__title">{{ event.topic }}</code>
          <ImpactAction :service-id="serviceId" :fact-ids="event.factIds" />
        </div>
        <dl v-if="event.participants.length" class="fact-card__details">
          <dt>{{ t('architecture.handlers') }}</dt>
          <dd>
            <code v-for="participant in event.participants" :key="participant">{{ participant }}</code>
          </dd>
        </dl>
        <FactEvidence :evidence="evidenceFor(diagram, event.evidenceIds)" />
      </li>
    </ul>
  </ArchitecturePage>
</template>
