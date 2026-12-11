<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { ApiClientError } from '@/api/http'
import { safeRedirect } from '@/auth/redirect'
import { signIn } from '@/auth/session'
import TelemetryPulseGraphic from '@/components/TelemetryPulseGraphic.vue'
import { useI18n } from '@/i18n'

const { t } = useI18n()
const route = useRoute()
const router = useRouter()

const username = ref('')
const password = ref('')
const passwordVisible = ref(false)
const submitting = ref(false)
const errorMessage = ref('')

const canSubmit = computed(() => Boolean(username.value.trim() && password.value))

async function submit() {
  if (submitting.value) return
  if (!canSubmit.value) {
    errorMessage.value = t('login.required')
    return
  }

  submitting.value = true
  errorMessage.value = ''
  try {
    await signIn(username.value.trim(), password.value)
    // Cleared before navigating so the credential does not stay in a live
    // component instance the router may keep alive.
    password.value = ''
    await router.replace(safeRedirect(route.query.redirect) ?? { name: 'chat' })
  } catch (error) {
    errorMessage.value =
      error instanceof ApiClientError ? error.message : t('login.failed')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="login">
    <div class="login__spread">
      <section class="login__dossier" aria-hidden="true">
        <div class="login__title-row">
          <h1 class="login__wordmark">ArchMind</h1>
        </div>
        <p class="login__tagline">{{ t('home.description') }}</p>
        <TelemetryPulseGraphic variant="login" />
        <div class="login__meta-bar">
          <span>EVIDENCE-GROUNDED</span>
          <span class="login__meta-sep"></span>
          <span>COMMIT-TRACED</span>
          <span class="login__meta-sep"></span>
          <span>VERIFIED GRAPH</span>
        </div>
      </section>

      <form class="login__card" novalidate @submit.prevent="submit">
        <div class="login__brand">
          <img class="login__mark" src="@/assets/archmind-mark.svg" alt="">
          <strong>ArchMind</strong>
        </div>

        <p v-if="errorMessage" class="form-alert" role="alert">{{ errorMessage }}</p>

        <label class="field field--wide">
          <span>{{ t('login.username') }}</span>
          <input
            v-model="username"
            name="username"
            autocomplete="username"
            autocapitalize="none"
            spellcheck="false"
            maxlength="200"
            required
            :placeholder="t('login.usernamePlaceholder')"
            :disabled="submitting"
          />
        </label>

        <label class="field field--wide">
          <span>{{ t('login.password') }}</span>
          <span class="login__password">
            <input
              v-model="password"
              name="password"
              :type="passwordVisible ? 'text' : 'password'"
              autocomplete="current-password"
              maxlength="400"
              required
              :disabled="submitting"
            />
            <button
              class="login__reveal"
              type="button"
              :aria-label="passwordVisible ? t('login.hidePassword') : t('login.showPassword')"
              :aria-pressed="passwordVisible"
              :disabled="submitting"
              @click="passwordVisible = !passwordVisible"
            >
              <svg
                v-if="passwordVisible"
                viewBox="0 0 24 24"
                width="17"
                height="17"
                fill="none"
                stroke="currentColor"
                stroke-width="1.8"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path d="M17.94 17.94A10.94 10.94 0 0 1 12 20c-7 0-11-8-11-8a21.8 21.8 0 0 1 5.06-5.94" />
                <path d="M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a21.8 21.8 0 0 1-2.16 3.19" />
                <path d="m1 1 22 22" />
              </svg>
              <svg
                v-else
                viewBox="0 0 24 24"
                width="17"
                height="17"
                fill="none"
                stroke="currentColor"
                stroke-width="1.8"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8Z" />
                <circle cx="12" cy="12" r="3" />
              </svg>
            </button>
          </span>
        </label>

        <button class="button button--primary login__submit" type="submit" :disabled="submitting">
          <span v-if="submitting" class="button-spinner" aria-hidden="true"></span>
          {{ submitting ? t('login.submitting') : t('login.submit') }}
        </button>
      </form>
    </div>
  </div>
</template>
