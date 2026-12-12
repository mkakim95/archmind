<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import type { CatalogService, ServiceDraft, ServiceGroup } from '@/api/types'
import { useI18n } from '@/i18n'
import { groupOptions } from '@/lib/groups'

const props = defineProps<{
  service?: CatalogService | null
  groups?: ServiceGroup[]
  busy?: boolean
  errorMessage?: string
  fieldErrors?: Record<string, string>
}>()

const emit = defineEmits<{
  submit: [draft: ServiceDraft]
  cancel: []
}>()

const { t } = useI18n()
const form = ref<HTMLFormElement>()
const draft = reactive<ServiceDraft>(emptyDraft())
const localErrors = ref<Record<string, string>>({})
const editing = computed(() => Boolean(props.service))
const groupChoices = computed(() => groupOptions(props.groups ?? []))
const repositoryPlaceholder = computed(() => {
  switch (draft.provider) {
    case 'GITHUB':
      return 'https://github.com/owner/repository.git'
    case 'GITEA':
      return 'https://gitea.example.com/owner/repository.git'
    default:
      return 'https://gitlab.example.com/group/repository.git'
  }
})

watch(
  () => props.service,
  (service) => {
    Object.assign(
      draft,
      service
        ? {
            name: service.name,
            provider: service.provider,
            repositoryUrl: service.repositoryUrl,
            providerProjectId: service.providerProjectId,
            indexedBranch: service.indexedBranch,
            groupId: service.groupId,
            active: service.active,
          }
        : emptyDraft(),
    )
    localErrors.value = {}
  },
  { immediate: true },
)

function emptyDraft(): ServiceDraft {
  return {
    name: '',
    provider: 'GITLAB',
    repositoryUrl: '',
    providerProjectId: null,
    indexedBranch: 'main',
    groupId: null,
    active: true,
  }
}

function fieldError(field: string): string | undefined {
  return localErrors.value[field] ?? props.fieldErrors?.[field]
}

watch([localErrors, () => props.fieldErrors, () => props.errorMessage], () => {
  const invalid = form.value?.querySelector<HTMLElement>('[aria-invalid="true"]')
  const alert = form.value?.querySelector<HTMLElement>('.form-alert')
  const target = invalid ?? alert
  target?.focus()
}, { flush: 'post' })

function submit() {
  const errors: Record<string, string> = {}
  if (!draft.name.trim()) errors.name = t('form.validation.name')
  if (!draft.repositoryUrl.trim()) errors.repositoryUrl = t('form.validation.repositoryUrl')
  const projectId = normalizedProjectId()
  if (projectId !== null && (!Number.isInteger(projectId) || projectId <= 0)) {
    errors.providerProjectId = t('form.validation.providerProjectId')
  }
  if (!draft.indexedBranch.trim()) errors.indexedBranch = t('form.validation.indexedBranch')
  localErrors.value = errors
  if (Object.keys(errors).length) return

  emit('submit', {
    ...draft,
    name: draft.name.trim(),
    repositoryUrl: draft.repositoryUrl.trim(),
    providerProjectId: projectId,
    indexedBranch: draft.indexedBranch.trim(),
    groupId: draft.groupId || null,
  })
}

/** An empty project id means the provider resolves it from the repository URL. */
function normalizedProjectId(): number | null {
  const value = draft.providerProjectId
  if (value === null || value === undefined || (value as unknown as string) === '') {
    return null
  }
  return Number(value)
}
</script>

<template>
  <form ref="form" class="service-form service-editor" novalidate @submit.prevent="submit">
    <div class="form-heading">
      <div>
        <h2>
          {{
            editing
              ? t('form.editService', { name: service?.name ?? '' })
              : t('form.registerService')
          }}
        </h2>
      </div>
      <button
        class="icon-button"
        type="button"
        :aria-label="t('form.close')"
        :disabled="busy"
        @click="emit('cancel')"
      >
        ×
      </button>
    </div>

    <div class="service-editor__body">
      <p v-if="errorMessage" class="form-alert" role="alert" tabindex="-1">{{ errorMessage }}</p>

      <div class="form-grid">
        <label class="field field--wide">
          <span>{{ t('form.serviceName') }}</span>
          <input
            v-model="draft.name"
            autofocus
            name="name"
            autocomplete="off"
            maxlength="255"
            :aria-invalid="Boolean(fieldError('name'))"
            :aria-describedby="fieldError('name') ? 'service-name-error' : undefined"
          />
          <small v-if="fieldError('name')" id="service-name-error" class="field-error">{{ fieldError('name') }}</small>
        </label>

        <label class="field">
          <span>{{ t('form.provider') }}</span>
          <select v-model="draft.provider" name="provider">
            <option value="GITLAB">GitLab</option>
            <option value="GITHUB">GitHub</option>
            <option value="GITEA">Gitea</option>
          </select>
        </label>

        <label class="field">
          <span>{{ t('form.indexedBranch') }}</span>
          <input
            v-model="draft.indexedBranch"
            name="indexedBranch"
            autocomplete="off"
            placeholder="main"
            maxlength="255"
            :aria-invalid="Boolean(fieldError('indexedBranch'))"
            :aria-describedby="fieldError('indexedBranch') ? 'service-branch-error' : undefined"
          />
          <small v-if="fieldError('indexedBranch')" id="service-branch-error" class="field-error">
            {{ fieldError('indexedBranch') }}
          </small>
        </label>

        <label class="field field--wide">
          <span>{{ t('form.repositoryUrl') }}</span>
          <input
            v-model="draft.repositoryUrl"
            name="repositoryUrl"
            autocomplete="url"
            :placeholder="repositoryPlaceholder"
            :aria-invalid="Boolean(fieldError('repositoryUrl'))"
            :aria-describedby="fieldError('repositoryUrl') ? 'service-repository-error' : undefined"
          />
          <small v-if="fieldError('repositoryUrl')" id="service-repository-error" class="field-error">
            {{ fieldError('repositoryUrl') }}
          </small>
        </label>

        <label class="field">
          <span>{{ t('form.providerProjectId') }}</span>
          <input
            v-model.number="draft.providerProjectId"
            name="providerProjectId"
            type="number"
            min="1"
            step="1"
            :placeholder="t('form.providerProjectIdPlaceholder')"
            :aria-invalid="Boolean(fieldError('providerProjectId'))"
            :aria-describedby="
              fieldError('providerProjectId') ? 'service-project-error' : 'service-project-hint'
            "
          />
          <small v-if="fieldError('providerProjectId')" id="service-project-error" class="field-error">
            {{ fieldError('providerProjectId') }}
          </small>
          <small v-else id="service-project-hint" class="field-hint">
            {{ t('form.providerProjectIdHint') }}
          </small>
        </label>

        <label class="field">
          <span>{{ t('form.group') }}</span>
          <select v-model="draft.groupId" name="groupId">
            <option :value="null">{{ t('form.noGroup') }}</option>
            <option v-for="choice in groupChoices" :key="choice.id" :value="choice.id">
              {{ choice.path }}
            </option>
          </select>
          <small class="field-hint">{{ t('form.groupHint') }}</small>
        </label>
      </div>

      <label class="switch-field">
        <input v-model="draft.active" name="active" type="checkbox" />
        <span class="switch-control" aria-hidden="true"></span>
        <span>
          <strong>{{ t('form.activeService') }}</strong>
          <small>{{ t('form.activeDescription') }}</small>
        </span>
      </label>

      <p class="form-detection-hint">
        <span aria-hidden="true">i</span>
        {{ t('form.detectedPropertiesHint') }}
      </p>
    </div>

    <div class="form-actions">
      <button class="button button--ghost" type="button" :disabled="busy" @click="emit('cancel')">
        {{ t('common.cancel') }}
      </button>
      <button class="button button--primary" type="submit" :disabled="busy">
        <span v-if="busy" class="button-spinner" aria-hidden="true"></span>
        {{ busy ? t('form.saving') : editing ? t('form.saveChanges') : t('form.register') }}
      </button>
    </div>
  </form>
</template>
