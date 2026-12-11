<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { signedInAs } from '@/auth/session'
import { useI18n } from '@/i18n'

const props = defineProps<{ selection: string[] }>()
const emit = defineEmits<{ apply: [ids: string[]] }>()
const { t } = useI18n()
interface Preset { name: string; ids: string[] }
const presets = ref<Preset[]>([])
const name = ref('')
const error = ref(false)
const key = computed(() => 'archmind.chat.scope.v1.' + JSON.stringify(signedInAs.value))
watch(key, storageKey => {
  error.value = false
  name.value = ''
  presets.value = []
  try {
    const data: unknown = JSON.parse(localStorage.getItem(storageKey) ?? '[]')
    if (Array.isArray(data)) presets.value = data.filter((p): p is Preset =>
      p && typeof p.name === 'string' && Array.isArray(p.ids) && p.ids.every((id: unknown) => typeof id === 'string'))
  } catch { error.value = true }
}, { immediate: true })

function persist(next: Preset[]) {
  try {
    localStorage.setItem(key.value, JSON.stringify(next))
    presets.value = next
    error.value = false
    return true
  } catch { error.value = true; return false }
}
const canSave = computed(() => props.selection.length && name.value.trim()
  && !presets.value.some(p => p.name === name.value.trim()))
function save() {
  if (canSave.value && persist([...presets.value, { name: name.value.trim(), ids: [...props.selection] }])) name.value = ''
}
</script>

<template>
  <details class="scope-presets">
    <summary>
      <span>{{ t('scope.presets') }}</span>
      <small v-if="presets.length">{{ presets.length }}</small>
      <span class="scope-chevron" aria-hidden="true"></span>
    </summary>
    <p>{{ t('scope.presetHint') }}</p>
    <div v-for="preset in presets" :key="preset.name" class="scope-preset-row">
      <button type="button" class="text-button scope-preset-apply" @click="emit('apply', preset.ids)">
        {{ preset.name }} ({{ preset.ids.length }})
      </button>
      <button type="button" class="text-button scope-preset-delete" :aria-label="t('scope.deletePreset', { name: preset.name })"
        @click="persist(presets.filter(p => p.name !== preset.name))">×</button>
    </div>
    <div class="scope-preset-row">
      <input v-model="name" class="scope-preset-name" @keydown.enter.prevent="save" maxlength="80"
        :placeholder="t('scope.presetName')" :aria-label="t('scope.presetName')" />
      <button type="button" class="text-button scope-preset-save" :disabled="!canSave" @click="save">{{ t('scope.save') }}</button>
    </div>
    <p v-if="error" role="alert">{{ t('scope.storageError') }}</p>
  </details>
</template>
