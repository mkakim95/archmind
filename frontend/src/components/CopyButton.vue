<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from '@/i18n'

const props = defineProps<{ text: string; label: string }>()
const { t } = useI18n()
const state = ref<'idle' | 'copied' | 'manual'>('idle')
watch(() => props.text, () => { state.value = 'idle' })

async function copy() {
  try {
    await navigator.clipboard.writeText(props.text)
    state.value = 'copied'
  } catch {
    state.value = 'manual'
  }
}
</script>
<template>
  <div>
    <button type="button" class="text-button" @click="copy">
      {{ state === 'copied' ? t('chat.copied') : label }}
    </button>
    <label v-if="state === 'manual'" class="manual-copy">
      {{ t('chat.copyManually') }}
      <textarea readonly :value="text" @focus="($event.target as HTMLTextAreaElement).select()" />
    </label>
  </div>
</template>
