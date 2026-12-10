<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  getLlmSettings,
  listLlmModels,
  testLlmSettings,
  updateLlmSettings,
} from '@/api/settings'
import { ApiClientError } from '@/api/http'
import type {
  LlmSettingsView,
  TestLlmSettingsResponse,
  UpdateLlmSettingsRequest,
} from '@/api/types'
import LlmSettingsForm from '@/components/LlmSettingsForm.vue'
import { useI18n } from '@/i18n'
import { formatDateTime } from '@/lib/format'

const { t } = useI18n()
const settings = ref<LlmSettingsView | null>(null)
const loading = ref(true)
const loadError = ref('')
const saving = ref(false)
const testing = ref(false)
const loadingModels = ref(false)
const formError = ref('')
const fieldErrors = ref<Record<string, string>>({})
const notice = ref('')
const models = ref<string[]>([])
const testResult = ref<TestLlmSettingsResponse | null>(null)

const selectedProviderName = computed(() => {
  const current = settings.value
  if (!current?.providerId) return t('settings.notConfigured')
  return (
    current.providers.find((provider) => provider.id === current.providerId)?.displayName ??
    current.providerId
  )
})
const configuredProviderUsesSecrets = computed(() => {
  const current = settings.value
  if (!current) return false
  if (current.configuredSecretKeys.length) return true
  return (
    current.providers
      .find((provider) => provider.id === current.providerId)
      ?.fields.some((field) => field.secret) === true
  )
})

onMounted(load)

async function load() {
  loading.value = true
  loadError.value = ''
  clearActionFeedback()
  try {
    settings.value = await getLlmSettings()
  } catch (error) {
    loadError.value = errorMessage(error, t('settings.loadError'))
  } finally {
    loading.value = false
  }
}

async function save(request: UpdateLlmSettingsRequest, adminToken: string) {
  saving.value = true
  clearActionFeedback()
  try {
    settings.value = await updateLlmSettings(request, adminToken)
    notice.value = t('settings.saved')
    models.value = []
  } catch (error) {
    applyActionError(error, t('settings.saveError'))
  } finally {
    saving.value = false
  }
}

async function testConnection(request: UpdateLlmSettingsRequest, adminToken: string) {
  testing.value = true
  clearActionFeedback()
  try {
    testResult.value = await testLlmSettings(request, adminToken)
  } catch (error) {
    applyActionError(error, t('settings.testError'))
  } finally {
    testing.value = false
  }
}

async function loadModels(request: UpdateLlmSettingsRequest, adminToken: string) {
  loadingModels.value = true
  clearActionFeedback()
  try {
    const response = await listLlmModels(request, adminToken)
    models.value = [...new Set(response.models.map((model) => model.trim()).filter(Boolean))]
      .sort((left, right) => left.localeCompare(right))
    notice.value = t('settings.modelsLoaded', { count: models.value.length })
  } catch (error) {
    applyActionError(error, t('settings.modelsError'))
  } finally {
    loadingModels.value = false
  }
}

function providerChanged() {
  models.value = []
  clearActionFeedback()
}

function clearActionFeedback() {
  formError.value = ''
  fieldErrors.value = {}
  notice.value = ''
  testResult.value = null
}

function applyActionError(error: unknown, fallback: string) {
  formError.value = errorMessage(error, fallback)
  if (error instanceof ApiClientError) fieldErrors.value = error.fieldErrors
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

function statusLabel(status: string): string {
  switch (status) {
    case 'READY':
      return t('settings.statusReady')
    case 'DISABLED':
      return t('settings.statusDisabled')
    case 'NOT_CONFIGURED':
      return t('settings.statusNotConfigured')
    case 'UNREACHABLE':
      return t('settings.statusUnreachable')
    case 'INVALID':
      return t('settings.statusInvalid')
    case 'SECRET_UNAVAILABLE':
      return t('settings.statusSecretUnavailable')
    default:
      return t('settings.statusUnknown')
  }
}

function statusTone(status: string): string {
  switch (status) {
    case 'READY':
      return 'success'
    case 'UNREACHABLE':
    case 'INVALID':
    case 'SECRET_UNAVAILABLE':
      return 'danger'
    case 'NOT_CONFIGURED':
      return 'warning'
    default:
      return 'neutral'
  }
}
</script>

<template>
  <section class="page-section" aria-labelledby="settings-title">
    <div class="page-heading">
      <div>
        <h1 id="settings-title">{{ t('settings.title') }}</h1>
        <p class="page-intro">{{ t('settings.description') }}</p>
      </div>
    </div>

    <div v-if="loading" class="loading-panel" role="status">
      <span class="large-spinner" aria-hidden="true"></span>
      {{ t('settings.loading') }}
    </div>

    <div v-else-if="loadError" class="empty-panel empty-panel--error" role="alert">
      <span class="empty-panel__icon" aria-hidden="true">!</span>
      <h2>{{ t('settings.unavailable') }}</h2>
      <p>{{ loadError }}</p>
      <button class="button button--secondary" type="button" @click="load">
        {{ t('common.tryAgain') }}
      </button>
    </div>

    <template v-else-if="settings">
      <div class="settings-overview" :aria-label="t('settings.summaryAria')">
        <div>
          <span>{{ t('settings.currentProvider') }}</span>
          <strong>{{ selectedProviderName }}</strong>
        </div>
        <div>
          <span>{{ t('settings.runtimeStatus') }}</span>
          <strong class="settings-status" :class="`settings-status--${statusTone(settings.status)}`">
            <span aria-hidden="true"></span>
            {{ statusLabel(settings.status) }}
          </strong>
        </div>
        <div>
          <span>{{ t('settings.lastUpdated') }}</span>
          <strong>{{ formatDateTime(settings.updatedAt) }}</strong>
        </div>
        <div>
          <span>{{ t('settings.writeProtection') }}</span>
          <strong>
            {{
              settings.writeProtection === 'TOKEN_REQUIRED'
                ? t('settings.tokenRequired')
                : settings.writeProtection === 'LOOPBACK_ONLY'
                  ? t('settings.loopbackOnly')
                  : t('settings.writeDisabled')
            }}
          </strong>
        </div>
      </div>

      <p
        v-if="settings.writeProtection === 'WRITE_DISABLED'"
        class="inline-notice"
        role="status"
      >
        {{ t('settings.writeDisabledHint') }}
      </p>
      <p
        v-if="!settings.secretStorageAvailable && configuredProviderUsesSecrets"
        class="inline-notice"
        role="status"
      >
        {{ t('settings.secretStorageUnavailable') }}
      </p>
      <p v-if="notice" class="success-banner" role="status">{{ notice }}</p>
      <p
        v-if="testResult"
        class="settings-test-result"
        :class="testResult.ok ? 'success-banner' : 'error-banner'"
        :role="testResult.ok ? 'status' : 'alert'"
      >
        <strong>
          {{ testResult.ok ? t('settings.testSucceeded') : t('settings.testFailed') }}
        </strong>
        <span>{{ testResult.message }}</span>
        <span v-if="testResult.ok">
          {{ t('settings.testLatency', { millis: testResult.latencyMillis }) }}
        </span>
      </p>

      <div v-if="!settings.providers.length" class="empty-panel">
        <span class="empty-panel__icon" aria-hidden="true">⌁</span>
        <h2>{{ t('settings.noProviders') }}</h2>
        <p>{{ t('settings.noProvidersHint') }}</p>
      </div>

      <LlmSettingsForm
        v-else
        :settings="settings"
        :models="models"
        :saving="saving"
        :testing="testing"
        :loading-models="loadingModels"
        :error-message="formError"
        :field-errors="fieldErrors"
        @submit="save"
        @test="testConnection"
        @models="loadModels"
        @provider-change="providerChanged"
      />
    </template>
  </section>
</template>
