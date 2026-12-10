<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { ApiClientError } from '@/api/http'
import { safeRedirect } from '@/auth/redirect'
import { signIn } from '@/auth/session'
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
    <form class="login__card" novalidate @submit.prevent="submit">
      <div class="login__brand">
        <img class="login__mark" src="@/assets/archmind-mark.svg" alt="">
        <strong>ArchMind</strong>
      </div>

<!--      <div class="login__heading">-->
<!--        <h1>{{ t('login.title') }}</h1>-->
<!--        <p>{{ t('login.description') }}</p>-->
<!--      </div>-->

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
            {{ passwordVisible ? '🙈' : '👁' }}
          </button>
        </span>
      </label>

      <button class="button button--primary login__submit" type="submit" :disabled="submitting">
        <span v-if="submitting" class="button-spinner" aria-hidden="true"></span>
        {{ submitting ? t('login.submitting') : t('login.submit') }}
      </button>
    </form>
  </div>
</template>
