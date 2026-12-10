<script setup lang="ts">
import { useI18n } from '@/i18n'

const { t } = useI18n()
</script>

<template>
  <section class="hero" aria-labelledby="hero-title">
    <p class="eyebrow">{{ t('home.eyebrow') }}</p>
    <h1 id="hero-title">{{ t('home.title') }}</h1>
    <p class="hero-copy">{{ t('home.description') }}</p>
    <div class="status-card" role="status">
      <span class="status-dot" aria-hidden="true"></span>
      <div>
        <strong>{{ t('home.foundationReady') }}</strong>
        <span>{{ t('home.foundationDescription') }}</span>
      </div>
    </div>
  </section>
</template>
