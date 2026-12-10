<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { askChat } from '@/api/chat'
import { listServices } from '@/api/catalog'
import type { CatalogService, ChatAnswer } from '@/api/types'
import EvidenceList from '@/components/EvidenceList.vue'
import MermaidDiagram from '@/components/MermaidDiagram.vue'
import StatusBadge from '@/components/StatusBadge.vue'
import { useI18n } from '@/i18n'
import {
  pathAvailabilityMessageKey,
  projectionAvailabilityMessageKey,
} from '@/lib/projectionAvailability'

const MAX_SERVICE_SELECTION = 50
const { locale, t } = useI18n()

const services = ref<CatalogService[]>([])
const selectedServiceIds = ref<string[]>([])
const question = ref('')
const loadingServices = ref(true)
const servicesError = ref('')
const submitting = ref(false)
const submitError = ref('')
const answer = ref<ChatAnswer | null>(null)
const sessionId = ref<string | undefined>()
const lastQuestion = ref('')

const activeServices = computed(() => services.value.filter((service) => service.active))
const selectedServices = computed(() =>
  activeServices.value.filter((service) => selectedServiceIds.value.includes(service.id)),
)
const canSubmit = computed(
  () =>
    question.value.trim().length > 0 &&
    selectedServiceIds.value.length > 0 &&
    selectedServiceIds.value.length <= MAX_SERVICE_SELECTION &&
    !submitting.value,
)
const selectionLimitReached = computed(
  () => selectedServiceIds.value.length >= MAX_SERVICE_SELECTION,
)
const displayedAnswer = computed(() => {
  if (!answer.value) return ''
  const pathKey = pathAvailabilityMessageKey(answer.value.pathAvailability)
  if (pathKey) return t(pathKey)
  const projectionKey = projectionAvailabilityMessageKey(answer.value.projectionAvailability)
  if (projectionKey) return t(projectionKey)
  return answer.value.status === 'INSUFFICIENT_DATA'
    ? t('chat.insufficientData')
    : answer.value.answer
})

onMounted(loadServices)

async function loadServices() {
  loadingServices.value = true
  servicesError.value = ''
  try {
    services.value = await listServices()
    selectedServiceIds.value = selectedServiceIds.value.filter((id) =>
      services.value.some((service) => service.id === id && service.active),
    )
  } catch (error) {
    servicesError.value = errorMessage(error, t('chat.servicesLoadError'))
  } finally {
    loadingServices.value = false
  }
}

async function submitQuestion() {
  if (!canSubmit.value) return
  submitting.value = true
  submitError.value = ''
  answer.value = null
  lastQuestion.value = question.value.trim()
  try {
    const response = await askChat({
      sessionId: sessionId.value,
      question: lastQuestion.value,
      serviceIds: [...selectedServiceIds.value],
      responseLocale: locale.value,
    })
    answer.value = response
    sessionId.value = response.sessionId
    question.value = ''
  } catch (error) {
    submitError.value = errorMessage(error, t('chat.answerError'))
  } finally {
    submitting.value = false
  }
}

function selectAll() {
  selectedServiceIds.value = activeServices.value
    .slice(0, MAX_SERVICE_SELECTION)
    .map((service) => service.id)
}

function clearSelection() {
  selectedServiceIds.value = []
}

function newConversation() {
  sessionId.value = undefined
  answer.value = null
  lastQuestion.value = ''
  submitError.value = ''
}

function selectionDisabled(serviceId: string): boolean {
  return selectionLimitReached.value && !selectedServiceIds.value.includes(serviceId)
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}
</script>

<template>
  <section class="chat-layout" aria-labelledby="chat-title">
    <aside class="service-selector" aria-labelledby="service-selection-title">
      <div class="selector-heading">
        <h2 id="service-selection-title">{{ t('chat.selectServices') }}</h2>
        <span class="count-pill">{{ selectedServiceIds.length }}</span>
      </div>

      <div v-if="loadingServices" class="selector-state" role="status">
        {{ t('chat.loadingCatalog') }}
      </div>
      <div v-else-if="servicesError" class="selector-state selector-state--error" role="alert">
        <p>{{ servicesError }}</p>
        <button class="text-button" type="button" @click="loadServices">
          {{ t('common.tryAgain') }}
        </button>
      </div>
      <div v-else-if="!activeServices.length" class="selector-state">
        <p>{{ t('chat.noActiveServices') }}</p>
        <RouterLink class="text-link" to="/services">{{ t('chat.openCatalog') }}</RouterLink>
      </div>
      <template v-else>
        <div class="selector-actions">
          <button class="text-button" type="button" @click="selectAll">
            {{ t('chat.selectAll') }}
          </button>
          <button class="text-button" type="button" @click="clearSelection">
            {{ t('chat.clear') }}
          </button>
        </div>
        <fieldset class="service-options">
          <legend class="sr-only">{{ t('chat.servicesLegend') }}</legend>
          <label
            v-for="service in activeServices"
            :key="service.id"
            class="service-option"
            :class="{ 'service-option--disabled': selectionDisabled(service.id) }"
          >
            <input
              v-model="selectedServiceIds"
              type="checkbox"
              :value="service.id"
              :disabled="selectionDisabled(service.id)"
            />
            <span class="check-control" aria-hidden="true">✓</span>
            <span class="service-option__copy">
              <strong>{{ service.name }}</strong>
              <small>{{ service.indexedBranch }}</small>
            </span>
            <StatusBadge :status="service.lastIndexingStatus" />
          </label>
        </fieldset>
      </template>

      <div class="selector-footer">
        <span>{{ t('chat.scopeHint') }}</span>
      </div>
    </aside>

    <div class="chat-workspace">
      <div class="chat-heading">
        <div>
          <h1 id="chat-title">{{ t('chat.title') }}</h1>
          <p>{{ t('chat.description') }}</p>
        </div>
        <button v-if="sessionId" class="button button--ghost" type="button" @click="newConversation">
          {{ t('chat.newConversation') }}
        </button>
      </div>

      <form class="question-composer" @submit.prevent="submitQuestion">
        <label for="architecture-question">{{ t('chat.question') }}</label>
        <textarea
          id="architecture-question"
          v-model="question"
          maxlength="8000"
          rows="4"
          :placeholder="t('chat.placeholder')"
          :disabled="submitting"
          @keydown.meta.enter="submitQuestion"
          @keydown.ctrl.enter="submitQuestion"
        ></textarea>
        <div class="composer-footer">
          <div class="selection-summary">
            <template v-if="selectedServices.length">
              <span v-for="service in selectedServices.slice(0, 3)" :key="service.id" class="scope-chip">
                {{ service.name }}
              </span>
              <span v-if="selectedServices.length > 3" class="scope-chip">+{{ selectedServices.length - 3 }}</span>
            </template>
            <span v-else class="composer-hint">{{ t('chat.selectAtLeastOne') }}</span>
          </div>
          <div class="composer-submit">
            <kbd class="composer-shortcut">{{ t('chat.submitShortcut') }}</kbd>
            <button class="button button--primary" type="submit" :disabled="!canSubmit">
              <span v-if="submitting" class="button-spinner" aria-hidden="true"></span>
              {{ submitting ? t('chat.findingEvidence') : t('chat.ask') }}
            </button>
          </div>
        </div>
      </form>

      <p v-if="submitError" class="error-banner" role="alert">{{ submitError }}</p>

      <div v-if="submitting" class="answer-loading" role="status">
        <span class="answer-loading__orb" aria-hidden="true"></span>
        <div>
          <strong>{{ t('chat.reviewingKnowledge') }}</strong>
          <span>{{ t('chat.searchingScope', { count: selectedServiceIds.length }) }}</span>
        </div>
      </div>

      <article v-else-if="answer" class="answer-panel" aria-labelledby="answer-heading">
        <header class="answer-panel__header">
          <div>
            <p class="eyebrow">{{ t('chat.answer') }}</p>
            <h2 id="answer-heading">{{ lastQuestion }}</h2>
          </div>
          <div class="answer-badges">
            <span class="mode-badge">
              {{ answer.mode === 'DIRECT' ? t('chat.directFact') : t('chat.groundedExplanation') }}
            </span>
            <span v-if="answer.status === 'INSUFFICIENT_DATA'" class="mode-badge mode-badge--warning">
              {{ t('chat.insufficientDataBadge') }}
            </span>
          </div>
        </header>
        <p
          class="answer-text"
          :class="{ 'answer-text--refusal': answer.status === 'INSUFFICIENT_DATA' }"
        >
          {{ displayedAnswer }}
        </p>

        <EvidenceList :evidence="answer.evidence" />
        <MermaidDiagram v-if="answer.diagram" :diagram="answer.diagram" />
      </article>
    </div>
  </section>
</template>
