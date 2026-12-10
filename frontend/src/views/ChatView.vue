<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { askChat, getChatSession } from '@/api/chat'
import { listServices } from '@/api/catalog'
import type { CatalogService, ConversationMessage } from '@/api/types'
import ChatReply from '@/components/ChatReply.vue'
import ChatSessionList from '@/components/ChatSessionList.vue'
import CopyButton from '@/components/CopyButton.vue'
import StatusBadge from '@/components/StatusBadge.vue'
import { useI18n } from '@/i18n'

const props = defineProps<{ sessionId?: string }>()
const router = useRouter()
const MAX_SERVICE_SELECTION = 50
const { locale, t } = useI18n()

const services = ref<CatalogService[]>([])
const selectedServiceIds = ref<string[]>([])
const question = ref('')
const loadingServices = ref(true)
const servicesError = ref('')
const submitting = ref(false)
const submitError = ref('')
const messages = ref<ConversationMessage[]>([])
const loadedId = ref<string>()
const loadingSession = ref(false)
const historyError = ref('')
const archived = ref(false)
const pendingQuestion = ref('')
const revision = ref(0)
let generation = 0
const shareUrl = computed(() => loadedId.value
  ? new URL(router.resolve({ name: 'chat', params: { sessionId: loadedId.value } }).href, window.location.href).href
  : '')

const activeServices = computed(() => services.value.filter((service) => service.active))
const selectedServices = computed(() =>
  activeServices.value.filter((service) => selectedServiceIds.value.includes(service.id)),
)
const canSubmit = computed(
  () =>
    question.value.trim().length > 0 &&
    selectedServiceIds.value.length > 0 &&
    selectedServiceIds.value.length <= MAX_SERVICE_SELECTION &&
    !submitting.value && !loadingSession.value && !historyError.value && !archived.value,
)
const selectionLimitReached = computed(
  () => selectedServiceIds.value.length >= MAX_SERVICE_SELECTION,
)
function activeSelection(ids: string[]) {
  return ids.filter(id => activeServices.value.some(service => service.id === id))
}

async function openSession(id?: string) {
  const token = ++generation
  loadedId.value = undefined
  messages.value = []
  question.value = ''
  pendingQuestion.value = ''
  archived.value = false
  submitting.value = false
  submitError.value = ''
  historyError.value = ''
  loadingSession.value = !!id
  if (!id) return
  try {
    const history = await getChatSession(id)
    if (token !== generation) return
    loadedId.value = history.sessionId
    archived.value = history.status === 'ARCHIVED'
    messages.value = history.messages
    const last = [...history.messages].reverse().find(m => m.role === 'USER')
    const scope = last?.selectedServiceIds ?? history.selectedServiceIds
    selectedServiceIds.value = loadingServices.value ? scope : activeSelection(scope)
  } catch (error) {
    if (token === generation) historyError.value = errorMessage(error, t('chat.sessionError'))
  } finally {
    if (token === generation) loadingSession.value = false
  }
}

watch(() => props.sessionId, id => {
  if (!id || id !== loadedId.value) void openSession(id)
}, { immediate: true })
onBeforeUnmount(() => { generation++ })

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
  const token = generation
  const content = question.value.trim()
  const scope = [...selectedServiceIds.value]
  pendingQuestion.value = content
  try {
    const response = await askChat({
      sessionId: loadedId.value, question: content, serviceIds: scope, responseLocale: locale.value,
    })
    revision.value++
    if (token !== generation) return
    messages.value.push(
      { id: response.messageId + '-question', role: 'USER', content, selectedServiceIds: scope, evidence: [] },
      { id: response.messageId, role: 'ASSISTANT', content: response.answer,
        selectedServiceIds: scope, mode: response.mode, status: response.status, evidence: response.evidence,
        pathAvailability: response.pathAvailability, projectionAvailability: response.projectionAvailability,
        details: { passages: response.passages ?? [], diagram: response.diagram } },
    )
    question.value = ''
    if (!loadedId.value) {
      loadedId.value = response.sessionId
      await router.push({ name: 'chat', params: { sessionId: response.sessionId } })
    }
  } catch (error) {
    if (token === generation) submitError.value = errorMessage(error, t('chat.answerError'))
  } finally {
    if (token === generation) {
      submitting.value = false
      pendingQuestion.value = ''
    }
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
  void router.push({ name: 'chat', params: { sessionId: '' } })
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
      <ChatSessionList :revision="revision" :current="loadedId" />
    </aside>

    <div class="chat-workspace">
      <div class="chat-heading">
        <div>
          <h1 id="chat-title">{{ t('chat.title') }}</h1>
          <p>{{ t('chat.description') }}</p>
        </div>
        <div class="chat-actions">
          <CopyButton v-if="loadedId" :label="t('chat.share')" :text="shareUrl" />
          <button v-if="loadedId || props.sessionId" class="button button--ghost" type="button" @click="newConversation">
            {{ t('chat.newConversation') }}
          </button>
        </div>
      </div>

      <p v-if="loadingSession" role="status">{{ t('chat.loadingSession') }}</p>
      <p v-if="historyError" class="error-banner" role="alert">{{ historyError }}
        <button class="text-button" @click="openSession(props.sessionId)">{{ t('common.tryAgain') }}</button>
      </p>
      <div class="chat-transcript">
        <template v-for="message in messages" :key="message.id">
          <ChatReply v-if="message.role === 'ASSISTANT'" :message="message" />
          <article v-else class="chat-question">
            <strong>{{ message.role === 'USER' ? t('chat.you') : t('chat.system') }}</strong>
            <p>{{ message.content }}</p>
          </article>
        </template>
        <article v-if="pendingQuestion" class="chat-question">
          <strong>{{ t('chat.you') }}</strong><p>{{ pendingQuestion }}</p>
        </article>
      </div>

      <div v-if="submitting" class="answer-loading" role="status">
        <span class="answer-loading__orb" aria-hidden="true"></span>
        <div>
          <strong>{{ t('chat.reviewingKnowledge') }}</strong>
          <span>{{ t('chat.searchingScope', { count: selectedServiceIds.length }) }}</span>
        </div>
      </div>

      <p v-if="submitError" class="error-banner" role="alert">{{ submitError }}</p>
      <p v-if="archived">{{ t('chat.archived') }}</p>
      <form v-if="!archived && !historyError && !loadingSession" class="question-composer" @submit.prevent="submitQuestion">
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

    </div>
  </section>
</template>
