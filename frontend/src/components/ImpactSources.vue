<script setup lang="ts">
import type { ImpactEvidence } from '@/api/impact'
import FactSourceLink from './FactSourceLink.vue'

defineProps<{ evidence: ImpactEvidence[] }>()
</script>

<template>
  <ul v-if="evidence.length" class="impact-sources">
    <li v-for="(source, index) in evidence" :key="index">
      <span>{{ source.repositoryName }}</span> · <FactSourceLink :source="source" />
    </li>
  </ul>
</template>

<style scoped>
.impact-sources { margin: .3rem 0 0; padding-inline-start: 1.2rem; color: var(--text-muted); font-size: .82rem; }
.impact-sources li + li { margin-top: .25rem; }
</style>
