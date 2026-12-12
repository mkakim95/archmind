<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from 'vue'
import type {
  LlmProviderCapability,
  LlmSettingValue,
  LlmSettingsField,
  LlmSettingsView,
  UpdateLlmSettingsRequest,
} from '@/api/types'
import { useI18n } from '@/i18n'

type ValidationMode = 'SAVE' | 'TEST' | 'MODELS'

const props = withDefaults(
  defineProps<{
    settings: LlmSettingsView
    models?: string[]
    saving?: boolean
    testing?: boolean
    loadingModels?: boolean
    fieldErrors?: Record<string, string>
  }>(),
  {
    models: () => [],
    saving: false,
    testing: false,
    loadingModels: false,
    fieldErrors: () => ({}),
  },
)

const emit = defineEmits<{
  submit: [request: UpdateLlmSettingsRequest, adminToken: string]
  test: [request: UpdateLlmSettingsRequest, adminToken: string]
  models: [request: UpdateLlmSettingsRequest, adminToken: string]
  providerChange: []
  edit: []
}>()

const { t } = useI18n()
const draft = reactive<{
  enabled: boolean
  providerId: string
  values: Record<string, LlmSettingValue>
}>({
  enabled: false,
  providerId: '',
  values: {},
})
const secretInputs = reactive<Record<string, string>>({})
const clearSecretKeys = ref<string[]>([])
const adminToken = ref('')
const form = ref<HTMLFormElement>()
const localErrors = ref<Record<string, string>>({})

const selectedProvider = computed(() =>
  props.settings.providers.find((provider) => provider.id === draft.providerId),
)
const actionBusy = computed(() => props.saving || props.testing || props.loadingModels)
const requiresAdminToken = computed(
  () => props.settings.writeProtection === 'TOKEN_REQUIRED',
)
const writesDisabled = computed(
  () => props.settings.writeProtection === 'WRITE_DISABLED',
)

watch(
  () => props.settings,
  (settings) => {
    draft.enabled = settings.enabled
    draft.providerId = settings.providerId ?? settings.providers[0]?.id ?? ''
    resetProviderValues(
      settings.providers.find((provider) => provider.id === draft.providerId),
      settings.providerId === draft.providerId ? settings.values : {},
    )
    replaceRecord(secretInputs, {})
    clearSecretKeys.value = []
    localErrors.value = {}
  },
  { immediate: true },
)

function changeProvider() {
  resetProviderValues(selectedProvider.value, {})
  replaceRecord(secretInputs, {})
  clearSecretKeys.value = []
  localErrors.value = {}
  emit('providerChange')
}

function resetProviderValues(
  provider: LlmProviderCapability | undefined,
  existingValues: Record<string, LlmSettingValue>,
) {
  const values: Record<string, LlmSettingValue> = {}
  provider?.fields.forEach((field) => {
    if (field.secret) return
    values[field.key] = Object.prototype.hasOwnProperty.call(existingValues, field.key)
      ? existingValues[field.key] ?? null
      : field.defaultValue
  })
  replaceRecord(draft.values, values)
}

function replaceRecord<T>(target: Record<string, T>, source: Record<string, T>) {
  Object.keys(target).forEach((key) => delete target[key])
  Object.assign(target, source)
}

function submit() {
  const request = buildRequest('SAVE')
  if (request) emit('submit', request, normalizedAdminToken())
}

function testConnection() {
  const request = buildRequest('TEST')
  if (request) emit('test', request, normalizedAdminToken())
}

function loadModels() {
  const request = buildRequest('MODELS')
  if (request) emit('models', request, normalizedAdminToken())
}

function buildRequest(mode: ValidationMode): UpdateLlmSettingsRequest | null {
  const provider = selectedProvider.value
  const errors = validate(provider, mode)
  localErrors.value = errors
  if (!provider || Object.keys(errors).length) {
    nextTick(() => form.value?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus())
    return null
  }

  const values: Record<string, LlmSettingValue> = {}
  const secrets: Record<string, string> = {}
  provider.fields.forEach((field) => {
    if (field.secret) {
      const secret = (secretInputs[field.key] ?? '').trim()
      if (secret) secrets[field.key] = secret
      return
    }
    values[field.key] = normalizedFieldValue(field)
  })

  const providerSecretKeys = new Set(
    provider.fields.filter((field) => field.secret).map((field) => field.key),
  )
  return {
    version: props.settings.version,
    enabled: draft.enabled,
    providerId: provider.id,
    values,
    secrets,
    clearSecretKeys: clearSecretKeys.value.filter((key) => providerSecretKeys.has(key)),
  }
}

function validate(
  provider: LlmProviderCapability | undefined,
  mode: ValidationMode,
): Record<string, string> {
  const errors: Record<string, string> = {}
  if (!provider) {
    errors.providerId = t('settings.validation.provider')
  }
  if (requiresAdminToken.value && !normalizedAdminToken()) {
    errors.adminToken = t('settings.validation.adminToken')
  }

  const enforceRequired = mode !== 'SAVE' || draft.enabled
  provider?.fields.forEach((field) => {
    const skipRequiredModel = mode === 'MODELS' && field.key === 'model'
    if (field.secret) {
      validateSecret(field, enforceRequired && !skipRequiredModel, errors)
      return
    }

    const value = normalizedFieldValue(field)
    const required = fieldRequired(field)
    if (
      enforceRequired &&
      required &&
      !skipRequiredModel &&
      field.kind === 'BOOLEAN' &&
      fieldMustBeTrue(field) &&
      value !== true
    ) {
      errors[field.key] = t('settings.validation.required', { field: field.label })
      return
    }
    if (enforceRequired && required && !skipRequiredModel && emptyValue(value)) {
      errors[field.key] = t('settings.validation.required', { field: field.label })
      return
    }
    if (emptyValue(value)) return

    if (typeof value === 'string') {
      const maxLength = field.kind === 'URL' ? 2048 : 512
      if (value.length > maxLength || /[\u0000-\u001f\u007f]/u.test(value)) {
        errors[field.key] = t('settings.validation.text')
        return
      }
    }
    if (field.kind === 'URL' && !validHttpUrl(String(value))) {
      errors[field.key] = t('settings.validation.url')
      return
    }
    if (
      field.kind === 'SELECT' &&
      !field.options.some((option) => option.value === String(value))
    ) {
      errors[field.key] = t('settings.validation.option')
      return
    }
    if (field.kind === 'NUMBER') {
      const numeric = Number(value)
      if (!Number.isFinite(numeric)) {
        errors[field.key] = t('settings.validation.number')
      } else if (field.min !== null && numeric < field.min) {
        errors[field.key] = t('settings.validation.minimum', { value: field.min })
      } else if (field.max !== null && numeric > field.max) {
        errors[field.key] = t('settings.validation.maximum', { value: field.max })
      } else if (
        field.step !== null &&
        field.step > 0 &&
        !approximatelyWhole((numeric - (field.min ?? 0)) / field.step)
      ) {
        errors[field.key] = t('settings.validation.step', { value: field.step })
      }
    }
  })
  return errors
}

function approximatelyWhole(value: number): boolean {
  return Math.abs(value - Math.round(value)) < 1e-9
}

function validateSecret(
  field: LlmSettingsField,
  enforceRequired: boolean,
  errors: Record<string, string>,
) {
  const secret = (secretInputs[field.key] ?? '').trim()
  const clearing = clearSecretKeys.value.includes(field.key)
  const configured = secretWasConfigured(field.key) && !clearing
  if (enforceRequired && field.required && !secret && !configured) {
    errors[field.key] = props.settings.secretStorageAvailable
      ? t('settings.validation.required', { field: field.label })
      : t('settings.validation.secretStorage')
    return
  }
  if ((secret || clearing) && !props.settings.secretStorageAvailable) {
    errors[field.key] = t('settings.validation.secretStorage')
    return
  }
  const maxLength = field.max ?? 8192
  if (secret && (secret.length > maxLength || /[\u0000-\u001f\u007f]/u.test(secret))) {
    errors[field.key] = t('settings.validation.secret')
  }
}

function normalizedFieldValue(field: LlmSettingsField): LlmSettingValue {
  const value = draft.values[field.key]
  if (field.kind === 'BOOLEAN') return Boolean(value)
  if (field.kind === 'NUMBER') {
    return value === '' || value === null || value === undefined ? null : Number(value)
  }
  return typeof value === 'string' ? value.trim() : value ?? null
}

function emptyValue(value: LlmSettingValue): boolean {
  return value === null || (typeof value === 'string' && !value.trim())
}

function validHttpUrl(value: string): boolean {
  try {
    const url = new URL(value)
    return url.protocol === 'http:' || url.protocol === 'https:'
  } catch {
    return false
  }
}

function fieldRequired(field: LlmSettingsField): boolean {
  return (
    field.required ||
    (field.constraints?.includes('MUST_BE_TRUE_FOR_NON_LOOPBACK_BASE_URL') === true &&
      !literalLoopbackUrl(String(draft.values.baseUrl ?? '')))
  )
}

function fieldMustBeTrue(field: LlmSettingsField): boolean {
  if (field.constraints?.includes('MUST_BE_TRUE')) return true
  return (
    field.constraints?.includes('MUST_BE_TRUE_FOR_NON_LOOPBACK_BASE_URL') === true &&
    !literalLoopbackUrl(String(draft.values.baseUrl ?? ''))
  )
}

function literalLoopbackUrl(value: string): boolean {
  try {
    const hostname = new URL(value).hostname.replace(/^\[|\]$/gu, '').toLowerCase()
    return hostname === 'localhost' || hostname === '::1' || /^127(?:\.\d{1,3}){3}$/u.test(hostname)
  } catch {
    return false
  }
}

function normalizedAdminToken(): string {
  return adminToken.value.trim()
}

function setTextValue(field: LlmSettingsField, event: Event) {
  draft.values[field.key] = (event.target as HTMLInputElement).value
  delete localErrors.value[field.key]
}

function setNumberValue(field: LlmSettingsField, event: Event) {
  const value = (event.target as HTMLInputElement).value
  draft.values[field.key] = value === '' ? '' : Number(value)
  delete localErrors.value[field.key]
}

function setBooleanValue(field: LlmSettingsField, event: Event) {
  draft.values[field.key] = (event.target as HTMLInputElement).checked
  delete localErrors.value[field.key]
}

function setSecret(field: LlmSettingsField, event: Event) {
  const value = (event.target as HTMLInputElement).value
  secretInputs[field.key] = value
  if (value) removeClearSecret(field.key)
  delete localErrors.value[field.key]
}

function clearAdminTokenError() {
  delete localErrors.value.adminToken
}

function toggleClearSecret(key: string) {
  emit('edit')
  if (clearSecretKeys.value.includes(key)) {
    removeClearSecret(key)
  } else {
    secretInputs[key] = ''
    clearSecretKeys.value = [...clearSecretKeys.value, key]
  }
  delete localErrors.value[key]
}

function removeClearSecret(key: string) {
  clearSecretKeys.value = clearSecretKeys.value.filter((candidate) => candidate !== key)
}

function secretWasConfigured(key: string): boolean {
  return (
    props.settings.providerId === draft.providerId &&
    props.settings.configuredSecretKeys.includes(key)
  )
}

function fieldError(key: string): string | undefined {
  return (
    localErrors.value[key] ??
    props.fieldErrors[key] ??
    props.fieldErrors[`values.${key}`] ??
    props.fieldErrors[`secrets.${key}`]
  )
}

function fieldInputId(field: LlmSettingsField): string {
  return `llm-setting-${safeId(field.key)}`
}

function fieldErrorId(field: LlmSettingsField): string {
  return `${fieldInputId(field)}-error`
}

function fieldHintId(field: LlmSettingsField): string {
  return `${fieldInputId(field)}-hint`
}

function secretStatusId(field: LlmSettingsField): string {
  return `${fieldInputId(field)}-secret-status`
}

function fieldDescribedBy(field: LlmSettingsField): string | undefined {
  const ids: string[] = []
  if (fieldError(field.key)) ids.push(fieldErrorId(field))
  if (field.hint) ids.push(fieldHintId(field))
  if (field.secret && secretWasConfigured(field.key)) ids.push(secretStatusId(field))
  return ids.length ? ids.join(' ') : undefined
}

function modelListId(field: LlmSettingsField): string {
  return `${fieldInputId(field)}-models`
}

function safeId(value: string): string {
  return value.replace(/[^a-zA-Z0-9_-]+/g, '-')
}

function safeDocumentationUrl(provider: LlmProviderCapability): string | null {
  if (!provider.documentationUrl) return null
  try {
    const url = new URL(provider.documentationUrl)
    return url.protocol === 'http:' || url.protocol === 'https:' ? url.toString() : null
  } catch {
    return null
  }
}

function fieldWide(field: LlmSettingsField): boolean {
  return field.kind !== 'NUMBER'
}
</script>

<template>
  <form ref="form" class="llm-settings-form" novalidate :aria-busy="actionBusy"
    @input="emit('edit')" @submit.prevent="submit">
    <div class="settings-editor">
      <section class="settings-panel settings-general" :aria-label="t('settings.general')">
        <div class="form-grid">
          <label class="field field--wide">
            <span>{{ t('settings.provider') }}</span>
            <select
              v-model="draft.providerId"
              name="providerId"
              :disabled="actionBusy"
              :aria-invalid="Boolean(fieldError('providerId'))"
              :aria-describedby="fieldError('providerId') ? 'llm-provider-error' : 'llm-provider-hint'"
              @change="changeProvider"
            >
              <option value="" disabled>{{ t('settings.selectProvider') }}</option>
              <option
                v-for="provider in settings.providers"
                :key="provider.id"
                :value="provider.id"
              >
                {{ provider.displayName }}
              </option>
            </select>
            <small v-if="fieldError('providerId')" id="llm-provider-error" class="field-error">
              {{ fieldError('providerId') }}
            </small>
            <small v-else id="llm-provider-hint" class="field-hint">
              {{ t('settings.providerHint') }}
            </small>
          </label>
        </div>

        <label class="switch-field settings-enabled-switch">
          <input v-model="draft.enabled" name="enabled" type="checkbox" :disabled="actionBusy" />
          <span class="switch-control" aria-hidden="true"></span>
          <span>
            <strong>{{ t('settings.enabled') }}</strong>
            <small>{{ t('settings.enabledHint') }}</small>
          </span>
        </label>
      </section>

      <section
        v-if="selectedProvider"
        class="settings-panel"
        aria-labelledby="llm-provider-settings"
      >
        <div class="settings-panel__heading">
          <div>
            <p class="eyebrow">{{ t('settings.providerConfiguration') }}</p>
            <h2 id="llm-provider-settings">{{ selectedProvider.displayName }}</h2>
            <p>{{ selectedProvider.description }}</p>
          </div>
          <a
            v-if="safeDocumentationUrl(selectedProvider)"
            class="text-link"
            :href="safeDocumentationUrl(selectedProvider) ?? undefined"
            target="_blank"
            rel="noopener noreferrer"
          >
            {{ t('settings.documentation') }}
          </a>
        </div>

        <div class="form-grid">
          <template v-for="field in selectedProvider.fields" :key="field.key">
            <label
              v-if="field.kind === 'BOOLEAN' && !field.secret"
              class="switch-field settings-boolean-field field--wide"
            >
              <input
                :id="fieldInputId(field)"
                :checked="Boolean(draft.values[field.key])"
                :name="field.key"
                type="checkbox"
                :disabled="actionBusy"
                :aria-invalid="Boolean(fieldError(field.key))"
                :aria-describedby="fieldDescribedBy(field)"
                @change="setBooleanValue(field, $event)"
              />
              <span class="switch-control" aria-hidden="true"></span>
              <span>
                <strong>{{ field.label }}</strong>
                <small v-if="field.hint">{{ field.hint }}</small>
                <small v-if="fieldError(field.key)" :id="fieldErrorId(field)" class="field-error">
                  {{ fieldError(field.key) }}
                </small>
              </span>
            </label>

            <label
              v-else
              class="field"
              :class="{ 'field--wide': fieldWide(field) }"
              :for="fieldInputId(field)"
            >
              <span>
                {{ field.label }}
                <small v-if="!fieldRequired(field)" class="field-optional">
                  {{ t('settings.optional') }}
                </small>
              </span>

              <div v-if="field.secret" class="secret-input">
                <input
                  :id="fieldInputId(field)"
                  :value="secretInputs[field.key] ?? ''"
                  :name="field.key"
                  type="password"
                  autocomplete="new-password"
                  spellcheck="false"
                  :maxlength="field.max ?? 8192"
                  :placeholder="field.placeholder ?? undefined"
                  :disabled="actionBusy || !settings.secretStorageAvailable"
                  :aria-invalid="Boolean(fieldError(field.key))"
                  :aria-describedby="fieldDescribedBy(field)"
                  @input="setSecret(field, $event)"
                />
                <button
                  v-if="secretWasConfigured(field.key) && settings.secretStorageAvailable"
                  class="text-button secret-input__action"
                  type="button"
                  :disabled="actionBusy"
                  @click="toggleClearSecret(field.key)"
                >
                  {{
                    clearSecretKeys.includes(field.key)
                      ? t('settings.undoClearSecret')
                      : t('settings.clearSecret')
                  }}
                </button>
              </div>

              <select
                v-else-if="field.kind === 'SELECT'"
                :id="fieldInputId(field)"
                :value="draft.values[field.key] ?? ''"
                :name="field.key"
                :disabled="actionBusy"
                :aria-invalid="Boolean(fieldError(field.key))"
                :aria-describedby="fieldDescribedBy(field)"
                @change="setTextValue(field, $event)"
              >
                <option
                  v-for="option in field.options"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </option>
              </select>

              <input
                v-else-if="field.kind === 'NUMBER'"
                :id="fieldInputId(field)"
                :value="draft.values[field.key] ?? ''"
                :name="field.key"
                type="number"
                :min="field.min ?? undefined"
                :max="field.max ?? undefined"
                :step="field.step ?? undefined"
                :placeholder="field.placeholder ?? undefined"
                :disabled="actionBusy"
                :aria-invalid="Boolean(fieldError(field.key))"
                :aria-describedby="fieldDescribedBy(field)"
                @input="setNumberValue(field, $event)"
              />

              <div v-else-if="field.key === 'model'" class="model-input">
                <input
                  :id="fieldInputId(field)"
                  :value="draft.values[field.key] ?? ''"
                  :name="field.key"
                  type="text"
                  autocomplete="off"
                  maxlength="512"
                  :list="modelListId(field)"
                  :placeholder="field.placeholder ?? undefined"
                  :disabled="actionBusy"
                  :aria-invalid="Boolean(fieldError(field.key))"
                  :aria-describedby="fieldDescribedBy(field)"
                  @input="setTextValue(field, $event)"
                />
                <button
                  class="button button--secondary"
                  type="button"
                  :disabled="actionBusy || writesDisabled"
                  @click="loadModels"
                >
                  <span v-if="loadingModels" class="button-spinner" aria-hidden="true"></span>
                  {{ loadingModels ? t('settings.loadingModels') : t('settings.loadModels') }}
                </button>
                <datalist :id="modelListId(field)">
                  <option v-for="model in models" :key="model" :value="model"></option>
                </datalist>
              </div>

              <input
                v-else
                :id="fieldInputId(field)"
                :value="draft.values[field.key] ?? ''"
                :name="field.key"
                :type="field.kind === 'PASSWORD' ? 'password' : field.kind === 'URL' ? 'url' : 'text'"
                :autocomplete="field.kind === 'PASSWORD' ? 'new-password' : 'off'"
                :spellcheck="field.kind === 'PASSWORD' ? false : undefined"
                :maxlength="field.kind === 'URL' ? 2048 : 512"
                :placeholder="field.placeholder ?? undefined"
                :disabled="actionBusy"
                :aria-invalid="Boolean(fieldError(field.key))"
                :aria-describedby="fieldDescribedBy(field)"
                @input="setTextValue(field, $event)"
              />

              <slot v-if="field.key === 'model' && !field.secret" name="model-feedback" />
              <small v-if="fieldError(field.key)" :id="fieldErrorId(field)" class="field-error">
                {{ fieldError(field.key) }}
              </small>
              <small v-if="field.hint" :id="fieldHintId(field)" class="field-hint">
                {{ field.hint }}
              </small>
              <small
                v-if="field.secret && secretWasConfigured(field.key)"
                :id="secretStatusId(field)"
                class="field-hint"
                :class="{ 'field-hint--warning': clearSecretKeys.includes(field.key) }"
              >
                {{
                  clearSecretKeys.includes(field.key)
                    ? t('settings.secretWillBeCleared')
                    : t('settings.secretConfigured')
                }}
              </small>
            </label>
          </template>
        </div>
      </section>
    </div>

    <section class="settings-panel settings-actions" aria-labelledby="settings-actions-title">
      <div class="settings-panel__heading">
        <div>
          <h2 id="settings-actions-title">{{ t('settings.actions') }}</h2>
          <p v-if="!writesDisabled">{{ t('settings.draftHint') }}</p>
        </div>
      </div>
      <p v-if="!requiresAdminToken" class="settings-access">
        {{ writesDisabled ? t('settings.writeDisabled') : t('settings.loopbackOnly') }}
      </p>
      <label v-if="requiresAdminToken" class="field" for="llm-settings-admin-token">
        <span>{{ t('settings.tokenRequired') }}</span>
        <input
          id="llm-settings-admin-token"
          v-model="adminToken"
          name="adminToken" required
          type="password"
          autocomplete="new-password"
          spellcheck="false"
          :placeholder="t('settings.adminTokenPlaceholder')"
          :disabled="actionBusy"
          :aria-invalid="Boolean(fieldError('adminToken'))"
          :aria-describedby="fieldError('adminToken') ? 'llm-admin-token-error' : 'llm-admin-token-hint'"
          @input="clearAdminTokenError"
        />
        <small v-if="fieldError('adminToken')" id="llm-admin-token-error" class="field-error">
          {{ fieldError('adminToken') }}
        </small>
        <small id="llm-admin-token-hint" class="field-hint">{{ t('settings.adminTokenHint') }}</small>
      </label>

      <slot name="feedback" />
      <div class="settings-form-actions">
        <button
          class="button button--secondary"
          type="button"
          :disabled="actionBusy || writesDisabled || !selectedProvider"
          @click="testConnection"
        >
          <span v-if="testing" class="button-spinner" aria-hidden="true"></span>
          {{ testing ? t('settings.testing') : t('settings.testConnection') }}
        </button>
        <button
          class="button button--primary"
          type="submit"
          :disabled="actionBusy || writesDisabled || !selectedProvider"
        >
          <span v-if="saving" class="button-spinner" aria-hidden="true"></span>
          {{ saving ? t('settings.saving') : t('settings.save') }}
        </button>
      </div>
    </section>
  </form>
</template>
