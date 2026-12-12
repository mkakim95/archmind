<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { authenticated, signOut } from '@/auth/session'
import EnvironmentPicker from '@/components/EnvironmentPicker.vue'
import GlobalFactSearch from '@/components/GlobalFactSearch.vue'
import ScrollProgressRail from '@/components/ScrollProgressRail.vue'
import ThemeToggle from '@/components/ThemeToggle.vue'
import { useI18n } from '@/i18n'

const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const mainContent = ref<HTMLElement>()
const signingOut = ref(false)

// The sign-in page is its own full-height screen: no navigation to offer while
// there is nothing yet to navigate to.
const showShell = computed(() => route.name !== 'login')

const scoped = computed(() => showShell.value &&
  (route.query?.environment !== undefined || route.query?.revision !== undefined))

function destination(path: string) {
  if (!scoped.value) return path
  const { environment, revision } = route.query
  return { path, query: { environment, revision } }
}

async function leave() {
  if (signingOut.value) return
  signingOut.value = true
  try {
    await signOut()
    await router.replace({ name: 'login' })
  } finally {
    signingOut.value = false
  }
}
</script>

<template>
  <a class="skip-link" href="#main-content" @click.prevent="mainContent?.focus()">{{ t('app.skipToContent') }}</a>
  <div class="app-shell">
    <ScrollProgressRail v-if="showShell" />
    <header v-if="showShell" class="app-header">
      <RouterLink class="brand" :to="destination('/chat')" :aria-label="t('app.brandAria')">
        <span class="brand-mark" aria-hidden="true">
          <img src="@/assets/archmind-mark.svg" alt="">
        </span>
        <span class="brand-copy">
          <strong>ArchMind</strong>
        </span>
      </RouterLink>

      <nav :aria-label="t('app.primaryNavigation')">
        <RouterLink
          :to="destination('/chat')"
          :class="{ 'router-link-active': route.path?.startsWith('/chat') }"
          :aria-current="route.path?.startsWith('/chat') ? 'page' : undefined"
        >
          {{ t('app.chat') }}
        </RouterLink>
        <RouterLink
          :to="destination('/services')"
          :class="{ 'router-link-active': route.path?.startsWith('/services') }"
          :aria-current="route.path?.startsWith('/services') ? 'page' : undefined"
        >
          {{ t('app.services') }}
        </RouterLink>
        <RouterLink :to="destination('/map')">{{ t('map.nav') }}</RouterLink>
        <RouterLink to="/operations">{{ t('operations.nav') }}</RouterLink>
      </nav>

      <div class="header-actions">
        <GlobalFactSearch v-if="authenticated && !scoped" />
        <ThemeToggle />
        <button
          v-if="authenticated"
          class="button button--ghost sign-out"
          type="button"
          :disabled="signingOut"
          :title="t('app.signOut')"
          :aria-label="t('app.signOut')"
          @click="leave"
        >
          <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor"
            stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M10 4H4v16h6m5-13 5 5-5 5m5-5H9" />
          </svg>
          <span>{{ t('app.signOut') }}</span>
        </button>
        <RouterLink
          class="settings-link"
          to="/settings"
          :aria-label="t('app.settings')"
          :title="t('app.settings')"
        >
          <svg
            class="settings-link__icon"
            viewBox="0 0 24 24"
            fill="none"
            aria-hidden="true"
          >
            <path
              d="M12 15.25a3.25 3.25 0 1 0 0-6.5 3.25 3.25 0 0 0 0 6.5Z"
            />
            <path
              d="M19.43 15a1.65 1.65 0 0 0 .33 1.82l.06.06-2.94 2.94-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21h-4v-.06a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06-2.94-2.94.06-.06A1.65 1.65 0 0 0 4.57 15a1.65 1.65 0 0 0-1.51-1H3v-4h.06a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06 2.94-2.94.06.06A1.65 1.65 0 0 0 9 4.57a1.65 1.65 0 0 0 1-1.51V3h4v.06a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06 2.94 2.94-.06.06A1.65 1.65 0 0 0 19.43 9c.12.37.5.98 1.51 1H21v4h-.06c-1.01.02-1.39.63-1.51 1Z"
            />
          </svg>
          <span class="sr-only">{{ t('app.settings') }}</span>
        </RouterLink>
      </div>
    </header>

    <main id="main-content" ref="mainContent" tabindex="-1">
      <EnvironmentPicker v-if="showShell && authenticated" :scoped="scoped" />
      <RouterView v-if="!scoped" />
    </main>
  </div>
</template>
