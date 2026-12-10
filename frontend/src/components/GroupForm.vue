<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import type { ServiceGroup, ServiceGroupDraft } from '@/api/types'
import { useI18n } from '@/i18n'
import { groupOptions } from '@/lib/groups'

const props = defineProps<{
  group?: ServiceGroup | null
  /** Preselected parent when the operator adds a subgroup from a group row. */
  parent?: ServiceGroup | null
  groups: ServiceGroup[]
  busy?: boolean
  errorMessage?: string
  fieldErrors?: Record<string, string>
}>()

const emit = defineEmits<{
  submit: [draft: ServiceGroupDraft]
  cancel: []
}>()

const { t } = useI18n()
const draft = reactive<ServiceGroupDraft>({ name: '', parentGroupId: null })
const localErrors = ref<Record<string, string>>({})
const editing = computed(() => Boolean(props.group))

/** A group can never be moved into itself or into one of its own subgroups. */
const parentChoices = computed(() =>
  groupOptions(props.groups).filter((candidate) => {
    if (!props.group) return true
    return (
      candidate.id !== props.group.id &&
      !candidate.path.startsWith(`${props.group.path}/`)
    )
  }),
)

watch(
  [() => props.group, () => props.parent],
  ([group, parent]) => {
    Object.assign(draft, {
      name: group?.name ?? '',
      parentGroupId: group ? group.parentGroupId : (parent?.id ?? null),
    })
    localErrors.value = {}
  },
  { immediate: true },
)

function fieldError(field: string): string | undefined {
  return localErrors.value[field] ?? props.fieldErrors?.[field]
}

function submit() {
  const name = draft.name.trim()
  if (!name) {
    localErrors.value = { name: t('groups.validation.name') }
    return
  }
  localErrors.value = {}
  emit('submit', { name, parentGroupId: draft.parentGroupId || null })
}
</script>

<template>
  <form class="service-form" novalidate @submit.prevent="submit">
    <div class="form-heading">
      <div>
        <h2>{{ editing ? t('groups.editGroup', { name: group?.name ?? '' }) : t('groups.newGroup') }}</h2>
      </div>
      <button class="icon-button" type="button" :aria-label="t('groups.close')" @click="emit('cancel')">
        ×
      </button>
    </div>

    <p v-if="errorMessage" class="form-alert" role="alert">{{ errorMessage }}</p>

    <div class="form-grid">
      <label class="field field--wide">
        <span>{{ t('groups.name') }}</span>
        <input
          v-model="draft.name"
          autofocus
          name="name"
          autocomplete="off"
          maxlength="255"
          :aria-invalid="Boolean(fieldError('name'))"
          :aria-describedby="fieldError('name') ? 'group-name-error' : undefined"
        />
        <small v-if="fieldError('name')" id="group-name-error" class="field-error">
          {{ fieldError('name') }}
        </small>
      </label>

      <label class="field field--wide">
        <span>{{ t('groups.parent') }}</span>
        <select v-model="draft.parentGroupId" name="parentGroupId">
          <option :value="null">{{ t('groups.topLevel') }}</option>
          <option v-for="choice in parentChoices" :key="choice.id" :value="choice.id">
            {{ choice.path }}
          </option>
        </select>
        <small class="field-hint">{{ t('groups.parentHint') }}</small>
      </label>
    </div>

    <div class="form-actions">
      <button class="button button--ghost" type="button" :disabled="busy" @click="emit('cancel')">
        {{ t('common.cancel') }}
      </button>
      <button class="button button--primary" type="submit" :disabled="busy">
        <span v-if="busy" class="button-spinner" aria-hidden="true"></span>
        {{ busy ? t('form.saving') : editing ? t('form.saveChanges') : t('groups.create') }}
      </button>
    </div>
  </form>
</template>
