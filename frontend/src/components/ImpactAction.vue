<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { useI18n } from '@/i18n'

const props = defineProps<{ serviceId: string; factIds: string[] }>()
const { t } = useI18n()
// Diagram IDs carry the node/relation prefix used by the renderer. The resolver uses stored UUIDs.
const target = computed(() => ({
  name: 'impact-resolve',
  params: { serviceId: props.serviceId },
  query: { factId: props.factIds.map(id => id.replace(/^(node|relation):/, '')) },
}))
</script>

<template>
  <RouterLink class="impact-action back-link" :to="target">{{ t('impact.title') }} →</RouterLink>
</template>

<style scoped>
.impact-action { margin-inline-start: auto; }
</style>
