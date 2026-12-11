<script setup lang="ts">
import { RouterLink } from 'vue-router'
import OdometerNumber from '@/components/OdometerNumber.vue'
import { useI18n } from '@/i18n'

/** One preview line: a short badge and the fact it labels. */
export interface SummaryPreview {
  id: string
  badge: string
  label: string
}

defineProps<{
  icon: string
  title: string
  description: string
  count: number
  preview: SummaryPreview[]
  to: string
  loading?: boolean
  incomplete?: boolean
  unavailableMessage?: string
}>()

const { t } = useI18n()
</script>

<template>
  <RouterLink class="architecture-card" :to="to">
    <header>
      <span class="architecture-group__icon" aria-hidden="true">{{ icon }}</span>
      <div>
        <h3>{{ title }}</h3>
        <p>{{ description }}</p>
      </div>
      <span class="count-pill"><OdometerNumber :value="count" /></span>
    </header>

    <div v-if="loading" class="architecture-group__state" role="status">
      {{ t('architecture.loading') }}
    </div>
    <div v-else-if="unavailableMessage" class="architecture-group__state" role="status">
      {{ unavailableMessage }}
    </div>
    <ul v-else-if="preview.length" class="architecture-card__preview">
      <li v-for="item in preview" :key="item.id">
        <span class="architecture-card__badge">{{ item.badge }}</span>
        <code>{{ item.label }}</code>
      </li>
    </ul>
    <div v-else class="architecture-group__state">
      <template v-if="incomplete">{{ t('architecture.noMatchesCapped') }}</template>
      <template v-else>{{ t('architecture.noneDetected') }}</template>
    </div>

    <footer v-if="!loading && count">
      <span v-if="count > preview.length">
        {{ t('architecture.andMore', { count: count - preview.length }) }}
      </span>
      <span class="architecture-card__more">
        {{ t('architecture.openSection') }}
        <span aria-hidden="true">→</span>
      </span>
    </footer>
  </RouterLink>
</template>
