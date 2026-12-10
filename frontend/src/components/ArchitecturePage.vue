<script setup lang="ts">
import { RouterLink } from 'vue-router'
import { useI18n } from '@/i18n'

defineProps<{
  serviceId: string
  serviceName: string
  icon: string
  title: string
  description: string
  count: number
  loading: boolean
  error: string
  notice: string
  empty: boolean
}>()

const { t } = useI18n()
</script>

<template>
  <section class="page-section architecture-page" aria-labelledby="architecture-page-title">
    <RouterLink class="back-link" :to="`/services/${serviceId}`">
      <span aria-hidden="true">←</span>
      {{ t('architecture.backToService', { name: serviceName || t('architecture.service') }) }}
    </RouterLink>

    <header class="architecture-page__header">
      <span class="architecture-group__icon" aria-hidden="true">{{ icon }}</span>
      <div>
        <h1 id="architecture-page-title">{{ title }}</h1>
        <p>{{ description }}</p>
      </div>
      <span class="count-pill">{{ count }}</span>
    </header>

    <p v-if="error" class="inline-notice inline-notice--error" role="alert">{{ error }}</p>
    <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>

    <div v-if="loading" class="loading-panel" role="status">
      <span class="large-spinner" aria-hidden="true"></span>
      {{ t('architecture.loading') }}
    </div>
    <div v-else-if="empty" class="empty-panel">
      <p>{{ t('architecture.noneDetected') }}</p>
    </div>
    <slot v-else></slot>
  </section>
</template>
