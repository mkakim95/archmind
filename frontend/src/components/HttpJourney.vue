<script setup lang="ts">
import type { Journey } from '@/api/environments'
import { useI18n } from '@/i18n'

defineProps<{ journey: Journey }>()
const { t } = useI18n()
</script>

<template>
  <h3>{{ journey.confirmed ? t('env.confirmed') : t('env.candidate') }}
    <code v-if="journey.confirmed && journey.endpoint">{{ journey.endpoint }}</code>
    <code v-if="!journey.confirmed">{{ journey.reason }}</code>
  </h3>
  <ol>
    <li v-for="(step, i) in journey.steps" :key="i">
      <strong>{{ step.serviceName }}</strong> · <code>{{ step.method }} {{ step.path }}</code>
      <ul>
        <li v-for="(origin, index) in step.evidence" :key="index">
          <a v-if="origin.url && /^https?:\/\//i.test(origin.url)" :href="origin.url" target="_blank" rel="noopener noreferrer">
            {{ origin.path }}:{{ origin.startLine }}–{{ origin.endLine }}
          </a>
          <span v-else>{{ origin.path }}:{{ origin.startLine }}–{{ origin.endLine }}</span>
          <small> · {{ origin.repositoryId }} @ {{ origin.commitSha }} · {{ origin.analyzerName }} {{ origin.analyzerVersion }}</small>
        </li>
      </ul>
    </li>
  </ol>
</template>

<style scoped>
ol > li { margin-block: .8rem; }
a { color: var(--accent); text-decoration: underline; }
small { color: var(--text-muted); }
</style>
