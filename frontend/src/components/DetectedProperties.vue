<script setup lang="ts">
import { computed } from 'vue'
import { useI18n, type MessageKey } from '@/i18n'
import {
  detectedProperties,
  type DetectedPropertyKind,
  type DetectedPropertySource,
} from '@/lib/detectedProperties'

const props = defineProps<{
  source: DetectedPropertySource
}>()

const { t } = useI18n()
const properties = computed(() => detectedProperties(props.source))
const labelKeys: Record<DetectedPropertyKind, MessageKey> = {
  language: 'detected.language',
  framework: 'detected.framework',
  buildTool: 'detected.buildTool',
}
</script>

<template>
  <dl
    v-if="properties.length"
    class="detected-properties"
    :aria-label="t('detected.ariaLabel')"
  >
    <div v-for="property in properties" :key="property.kind">
      <dt>{{ t(labelKeys[property.kind]) }}</dt>
      <dd :title="property.value">{{ property.value }}</dd>
    </div>
  </dl>
  <p v-else class="detected-properties__empty">
    {{ t('detected.notAvailable') }}
  </p>
</template>
