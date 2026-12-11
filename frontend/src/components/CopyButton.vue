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
  <div class="copy-control">
    <button type="button" class="copy-button" :class="{ 'copy-button--copied': state === 'copied' }" @click="copy">
      <svg
        v-if="state === 'copied'"
        viewBox="0 0 24 24"
        width="14"
        height="14"
        fill="none"
        stroke="currentColor"
        stroke-width="2.2"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M20 6 9 17l-5-5" />
      </svg>
      <svg
        v-else
        viewBox="0 0 24 24"
        width="14"
        height="14"
        fill="none"
        stroke="currentColor"
        stroke-width="1.8"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <rect x="9" y="9" width="13" height="13" rx="2" />
        <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
      </svg>
      <span>{{ state === 'copied' ? t('chat.copied') : label }}</span>
    </button>
    <label v-if="state === 'manual'" class="manual-copy">
      {{ t('chat.copyManually') }}
      <textarea readonly :value="text" @focus="($event.target as HTMLTextAreaElement).select()" />
    </label>
  </div>
</template>
