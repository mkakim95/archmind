<script setup lang="ts">
import { onBeforeUnmount, onMounted } from 'vue'
import { useI18n, type MessageKey } from '@/i18n'
import { useTheme, watchSystemTheme, type ThemePreference } from '@/theme'

interface ThemeOption {
  value: ThemePreference
  labelKey: MessageKey
}

const OPTIONS: readonly ThemeOption[] = [
  { value: 'system', labelKey: 'app.themeSystem' },
  { value: 'light', labelKey: 'app.themeLight' },
  { value: 'dark', labelKey: 'app.themeDark' },
]

const { t } = useI18n()
const { themePreference, setThemePreference } = useTheme()

let stopWatchingSystem: (() => void) | undefined

onMounted(() => {
  stopWatchingSystem = watchSystemTheme()
})
onBeforeUnmount(() => stopWatchingSystem?.())
</script>

<template>
  <div class="theme-switch" role="group" :aria-label="t('app.theme')">
    <button
      v-for="option in OPTIONS"
      :key="option.value"
      class="theme-switch__option"
      type="button"
      :class="{ 'theme-switch__option--active': themePreference === option.value }"
      :aria-pressed="themePreference === option.value"
      :title="t(option.labelKey)"
      @click="setThemePreference(option.value)"
    >
      <svg class="theme-switch__icon" viewBox="0 0 24 24" fill="none" aria-hidden="true">
        <template v-if="option.value === 'system'">
          <rect x="3" y="4" width="18" height="12" rx="2" />
          <path d="M9 20h6M12 16v4" />
        </template>
        <template v-else-if="option.value === 'light'">
          <circle cx="12" cy="12" r="4" />
          <path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4" />
        </template>
        <template v-else>
          <path d="M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5Z" />
        </template>
      </svg>
      <span class="sr-only">{{ t(option.labelKey) }}</span>
    </button>
  </div>
</template>
