<script setup lang="ts">
import { computed } from 'vue'
import { statusLabel, statusTone } from '@/lib/format'

const props = defineProps<{
  status: string | null | undefined
  interactive?: boolean
  hint?: string
}>()

const emit = defineEmits<{ (event: 'select'): void }>()

const label = computed(() => statusLabel(props.status))
const tone = computed(() => statusTone(props.status))
const badgeClasses = computed(() => [
  `status-badge--${tone.value}`,
  {
    'status-badge--pending':
      props.status === 'PENDING' || props.status === 'EMBEDDING_PENDING',
    'status-badge--indexing': props.status === 'RUNNING',
  },
])
</script>

<template>
  <button
    v-if="interactive"
    class="status-badge status-badge--interactive"
    :class="badgeClasses"
    type="button"
    :title="hint"
    @click="emit('select')"
  >
    <span class="status-badge__dot" aria-hidden="true"></span>
    {{ label }}
  </button>
  <span v-else class="status-badge" :class="badgeClasses">
    <span class="status-badge__dot" aria-hidden="true"></span>
    {{ label }}
  </span>
</template>
