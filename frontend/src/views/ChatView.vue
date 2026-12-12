<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { askChat, getChatSession } from '@/api/chat'
import { listServices } from '@/api/catalog'
import type { CatalogService, ConversationMessage } from '@/api/types'
import ChatReply from '@/components/ChatReply.vue'
import ChatSessionList from '@/components/ChatSessionList.vue'
import CopyButton from '@/components/CopyButton.vue'
import ChatScopePicker from '@/components/ChatScopePicker.vue'
import OdometerNumber from '@/components/OdometerNumber.vue'
import TelemetryPulseGraphic from '@/components/TelemetryPulseGraphic.vue'
import { chatDraftKey, readChatDraft, writeChatDraft } from '@/lib/chatDraft'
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
const pendingQuestion = ref<ConversationMessage>()
const transcript = computed(() => pendingQuestion.value ? [...messages.value, pendingQuestion.value] : messages.value)
const serviceNames = computed(() => new Map(services.value.map(service => [service.id, service.name])))
const scopeHint = computed(() => t('chat.scopeHint', {
  count: selectedServiceIds.value.length, limit: MAX_SERVICE_SELECTION,
}))
const starting = computed(() => !props.sessionId && !loadedId.value && !transcript.value.length)
const submitModifier = /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘' : 'Ctrl'
const mobileLayout = window.matchMedia?.('(max-width: 760px)')
const narrowScreen = ref(mobileLayout?.matches ?? false)
const mobilePanel = ref<'services' | 'history'>()
const servicesToggle = ref<HTMLButtonElement>()
const historyToggle = ref<HTMLButtonElement>()
const questionField = ref<HTMLTextAreaElement>()

function closePanel() {
  if (!mobilePanel.value) return
  const toggle = mobilePanel.value === 'services' ? servicesToggle : historyToggle
  mobilePanel.value = undefined
  toggle.value?.focus()
}

function syncLayout() {
  narrowScreen.value = mobileLayout?.matches ?? false
  mobilePanel.value = undefined
}
onMounted(() => {
  syncLayout()
  mobileLayout?.addEventListener('change', syncLayout)
})
onBeforeUnmount(() => mobileLayout?.removeEventListener('change', syncLayout))
const revision = ref(0)
const selector = ref<HTMLElement>()
const draftKey = computed(() => chatDraftKey(props.sessionId))
const draftQuestion = computed({
  get: () => question.value,
  set: (value: string) => {
    question.value = value
    saveDraft()
  },
})
function saveDraft() {
  writeChatDraft(draftKey.value, { question: question.value, serviceIds: selectedServiceIds.value })
}
function updateScope(ids: string[]) {
  selectedServiceIds.value = ids
  saveDraft()
}
function removeService(id: string) {
  updateScope(selectedServiceIds.value.filter(selectedId => selectedId !== id))
  void finishSelection()
}
async function finishSelection() {
  mobilePanel.value = undefined
  await nextTick()
  if (questionField.value && !questionField.value.disabled) questionField.value.focus()
  else servicesToggle.value?.focus()
}
async function chooseServices() {
  if (narrowScreen.value) mobilePanel.value = 'services'
  await nextTick()
  selector.value?.querySelector<HTMLInputElement>('input[type=search]')?.focus()
}
let generation = 0
const shareUrl = computed(() => loadedId.value
  ? new URL(router.resolve({ name: 'chat', params: { sessionId: loadedId.value } }).href, window.location.href).href
  : '')

const activeServices = computed(() => services.value.filter((service) => service.active))
const selectedServices = computed(() =>
  activeServices.value.filter((service) => selectedServiceIds.value.includes(service.id)),
)
const visibleServices = computed(() => selectedServices.value.slice(0, narrowScreen.value ? 1 : 3))
const moreServices = computed(() => selectedServices.value.length - visibleServices.value.length)
const canSubmit = computed(
  () =>
    question.value.trim().length > 0 &&
    selectedServiceIds.value.length > 0 &&
    selectedServiceIds.value.length <= MAX_SERVICE_SELECTION &&
    !loadingServices.value && !servicesError.value && !submitting.value && !loadingSession.value && !historyError.value && !archived.value,
)
function activeSelection(ids: string[]) {
  return ids.filter(id => activeServices.value.some(service => service.id === id))
}

async function openSession(id?: string) {
  const token = ++generation
  loadedId.value = undefined
  messages.value = []
  const draft = readChatDraft(draftKey.value)
  question.value = draft?.question ?? ''
  const ids = draft?.serviceIds ?? []
  selectedServiceIds.value = loadingServices.value ? ids : activeSelection(ids)
  pendingQuestion.value = undefined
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
    const scope = readChatDraft(draftKey.value)?.serviceIds ?? last?.selectedServiceIds ?? history.selectedServiceIds
    selectedServiceIds.value = loadingServices.value ? scope : activeSelection(scope)
  } catch (error) {
    if (token === generation) historyError.value = errorMessage(error, t('chat.sessionError'))
  } finally {
    if (token === generation) loadingSession.value = false
  }
}

watch(() => props.sessionId, id => {
  mobilePanel.value = undefined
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
  const submittedKey = draftKey.value
  const submittedDraft = readChatDraft(submittedKey)
  const content = question.value.trim()
  const scope = [...selectedServiceIds.value]
  pendingQuestion.value = { id: 'pending', role: 'USER', content, selectedServiceIds: scope, evidence: [] }
  try {
    const response = await askChat({
      sessionId: loadedId.value, question: content, serviceIds: scope, responseLocale: locale.value,
    })
    // A late response may arrive after the user has begun another draft.
    if (token === generation || JSON.stringify(readChatDraft(submittedKey)) === JSON.stringify(submittedDraft)) {
      writeChatDraft(submittedKey, null)
    }
    revision.value++
    if (token !== generation) return
    pendingQuestion.value = undefined
    messages.value.push(
      { id: response.messageId + '-question', role: 'USER', content, selectedServiceIds: scope, evidence: [] },
      { id: response.messageId, role: 'ASSISTANT', content: response.answer,
        selectedServiceIds: scope, mode: response.mode, status: response.status, evidence: response.evidence,
        pathAvailability: response.pathAvailability, projectionAvailability: response.projectionAvailability,
        details: { passages: response.passages ?? [], diagram: response.diagram, diagnostics: response.diagnostics } },
    )
    question.value = ''
    if (scope.length !== selectedServiceIds.value.length || scope.some((id, index) => id !== selectedServiceIds.value[index])) {
      writeChatDraft(chatDraftKey(response.sessionId), { question: '', serviceIds: selectedServiceIds.value })
    }
    if (!loadedId.value) {
      loadedId.value = response.sessionId
      await router.push({ name: 'chat', params: { sessionId: response.sessionId } })
    }
  } catch (error) {
    if (token === generation) submitError.value = errorMessage(error, t('chat.answerError'))
  } finally {
    if (token === generation) {
      submitting.value = false
      pendingQuestion.value = undefined
    }
  }
}

function newConversation() {
  void router.push({ name: 'chat', params: { sessionId: '' } })
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}
</script>

<template>
  <section class="chat-layout" aria-labelledby="chat-title">
    <aside class="service-selector" :aria-label="t('chat.selectServices')" @keydown.esc="closePanel">
      <div v-if="narrowScreen" class="chat-tools">
        <button ref="servicesToggle" type="button" aria-controls="chat-services"
          :aria-expanded="mobilePanel === 'services'"
          @click="mobilePanel = mobilePanel === 'services' ? undefined : 'services'">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="m12 3 10 5-10 5L2 8zM2 12l10 5 10-5M2 16l10 5 10-5" />
          </svg>
          {{ t('app.services') }}
          <span class="scope-count">
            <span class="sr-only">{{ scopeHint }}</span>
            <span aria-hidden="true">{{ selectedServiceIds.length }} / {{ MAX_SERVICE_SELECTION }}</span>
          </span>
        </button>
        <button ref="historyToggle" type="button" aria-controls="chat-history"
          :aria-expanded="mobilePanel === 'history'"
          @click="mobilePanel = mobilePanel === 'history' ? undefined : 'history'">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M3 4v6h6M3 10a9 9 0 1 1 2 8M12 7v5l3 2" />
          </svg>
          {{ t('chat.history') }}
        </button>
      </div>
      <div v-else class="selector-heading">
        <h2>{{ t('chat.selectServices') }}</h2>
        <span class="scope-count" :title="scopeHint">
          <span class="sr-only">{{ scopeHint }}</span>
          <span aria-hidden="true"><OdometerNumber :value="selectedServiceIds.length" /> / {{ MAX_SERVICE_SELECTION }}</span>
        </span>
      </div>

      <div v-show="!narrowScreen || mobilePanel === 'services'" id="chat-services" ref="selector">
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
          <ChatScopePicker :model-value="selectedServiceIds" :services="activeServices"
            :limit="MAX_SERVICE_SELECTION" @update:model-value="updateScope" />
          <button v-if="narrowScreen" class="button button--primary scope-done" type="button" @click="finishSelection">
            {{ t('chat.done') }}
          </button>
        </template>
      </div>
      <div v-show="!narrowScreen || mobilePanel === 'history'" id="chat-history">
        <ChatSessionList :revision="revision" :current="loadedId" />
      </div>
    </aside>

    <div class="chat-workspace" :class="{ 'chat-workspace--start': starting }">
      <div v-if="starting" class="chat-welcome">
        <svg class="chat-illustration" viewBox="0 0 200 60" fill="none" stroke="currentColor" stroke-width="1.5" aria-hidden="true">
          <path d="M8 30h184" stroke-dasharray="2 4" opacity=".5" />
          <path d="M26 30h12c16 0 16-20 32-20h6c12 0 12 20 24 20s12 20 24 20h6c16 0 16-20 32-20h12" />
          <path d="M26 30h12c16 0 16 20 32 20h6c12 0 12-20 24-20s12-20 24-20h6c16 0 16 20 32 20h12" opacity=".5" />
          <g fill="var(--bg)">
            <circle cx="26" cy="30" r="3" /><circle cx="174" cy="30" r="3" />
            <circle cx="73" cy="10" r="4" /><circle cx="127" cy="50" r="4" />
            <circle cx="73" cy="50" r="3" /><circle cx="127" cy="10" r="3" />
          </g>
          <circle cx="100" cy="30" r="10" fill="var(--accent-soft)" />
          <circle cx="100" cy="30" r="4" fill="currentColor" />
        </svg>
        <h1 id="chat-title">{{ t('chat.title') }}</h1>
        <p>{{ t('chat.description') }}</p>
      </div>
      <div v-else class="chat-heading">
        <h1 id="chat-title">{{ t('app.chat') }}</h1>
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
        <template v-for="message in transcript" :key="message.id">
          <ChatReply v-if="message.role === 'ASSISTANT'" :message="message" />
          <article v-else class="chat-question">
            <strong>{{ message.role === 'USER' ? t('chat.you') : t('chat.system') }}</strong>
            <p>{{ message.content }}</p>
            <template v-if="message.role === 'USER' && message.selectedServiceIds?.length">
              <details v-if="message.selectedServiceIds.length > 3" class="question-scope">
                <summary>{{ t('chat.questionScope') }} ({{ message.selectedServiceIds.length }})</summary>
                {{ message.selectedServiceIds.map(id => serviceNames.get(id) ?? id).join(', ') }}
              </details>
              <small v-else class="question-scope">{{ t('chat.questionScope') }} ·
                {{ message.selectedServiceIds.map(id => serviceNames.get(id) ?? id).join(', ') }}
              </small>
            </template>
          </article>
        </template>
      </div>

      <div v-if="submitting" class="answer-loading" role="status">
        <TelemetryPulseGraphic />
        <div>
          <strong>{{ t('chat.reviewingKnowledge') }}</strong>
          <span>{{ t('chat.searchingScope', { count: pendingQuestion?.selectedServiceIds.length ?? 0 }) }}</span>
        </div>
      </div>

      <p v-if="submitError" class="error-banner" role="alert">{{ submitError }}</p>
      <p v-if="archived">{{ t('chat.archived') }}</p>
      <form v-if="!archived && !historyError && !loadingSession" class="question-composer" @submit.prevent="submitQuestion">
        <div v-if="!loadingServices && !servicesError && !activeServices.length" class="empty-chat-scope">
          <span>{{ t('chat.noActiveServices') }}</span>
          <RouterLink class="text-link" to="/services">{{ t('chat.openCatalog') }}</RouterLink>
        </div>
        <label class="sr-only" for="architecture-question">{{ t('chat.question') }}</label>
        <textarea
          ref="questionField"
          id="architecture-question"
          v-model="draftQuestion"
          maxlength="8000"
          rows="3"
          :placeholder="t('chat.placeholder')"
          :disabled="submitting"
          @keydown.meta.enter.prevent="submitQuestion"
          @keydown.ctrl.enter.prevent="submitQuestion"
        ></textarea>
        <div class="composer-footer">
          <div class="selection-summary">
            <template v-if="selectedServices.length">
              <button v-for="service in visibleServices" :key="service.id" type="button"
                class="scope-chip" :aria-label="t('chat.removeService', { name: service.name })"
                :title="service.name" @click="removeService(service.id)">
                <span>{{ service.name }}</span>
                <svg viewBox="0 0 16 16" aria-hidden="true"><path d="m4 4 8 8m0-8-8 8" /></svg>
              </button>
              <button v-if="moreServices" type="button" class="scope-more"
                :aria-label="t('chat.moreServices', { count: moreServices })"
                @click="chooseServices">+{{ moreServices }}</button>
            </template>
            <span v-else-if="loadingServices" class="composer-hint">{{ t('chat.loadingCatalog') }}</span>
            <button v-else-if="servicesError" class="text-button" type="button" @click="loadServices">{{ t('common.tryAgain') }}</button>
            <button v-else-if="activeServices.length" class="scope-add" type="button" @click="chooseServices">
              <svg viewBox="0 0 16 16" aria-hidden="true"><path d="M8 2v12M2 8h12" /></svg>
              {{ t('chat.selectServices') }}
            </button>
          </div>
          <div class="composer-submit">
            <kbd class="composer-shortcut">{{ t('chat.submitShortcut', { modifier: submitModifier }) }}</kbd>
            <button class="button button--primary" type="submit" :disabled="!canSubmit">
              <span v-if="submitting" class="button-spinner" aria-hidden="true"></span>
              {{ submitting ? t('chat.findingEvidence') : t('chat.ask') }}
              <svg v-if="!submitting" viewBox="0 0 20 20" aria-hidden="true"><path d="M10 16V4M4 10l6-6 6 6" /></svg>
            </button>
          </div>
        </div>
      </form>

    </div>
  </section>
</template>
