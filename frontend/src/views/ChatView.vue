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
const mobileHistoryOpen = ref(false)
const mobileHistoryHost = ref<HTMLElement>()
const narrowScreen = ref(false)
const mobileLayout = window.matchMedia?.('(max-width: 760px)')
function syncLayout() {
  narrowScreen.value = mobileLayout?.matches ?? false
  if (!narrowScreen.value) mobileHistoryOpen.value = false
}
onMounted(() => {
  syncLayout()
  mobileLayout?.addEventListener('change', syncLayout)
})
onBeforeUnmount(() => mobileLayout?.removeEventListener('change', syncLayout))
const revision = ref(0)
const mobileScopeOpen = ref(false)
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
async function chooseServices() {
  mobileScopeOpen.value = true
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
  mobileHistoryOpen.value = false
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
    <aside
      ref="selector"
      class="service-selector"
      :class="{ 'service-selector--mobile-open': mobileScopeOpen }"
      aria-labelledby="service-selection-title"
    >
      <div class="selector-heading">
        <h2 id="service-selection-title">{{ t('chat.selectServices') }}</h2>
        <div class="selector-heading__right">
          <span class="scope-count" :title="t('chat.scopeHint', { count: selectedServiceIds.length, limit: MAX_SERVICE_SELECTION })">
            <span class="sr-only">{{ t('chat.scopeHint', { count: selectedServiceIds.length, limit: MAX_SERVICE_SELECTION }) }}</span>
            <span aria-hidden="true"><OdometerNumber :value="selectedServiceIds.length" /> / {{ MAX_SERVICE_SELECTION }}</span>
          </span>
          <button
            type="button"
            class="mobile-panel-toggle"
            :aria-expanded="mobileScopeOpen"
            :aria-label="t('chat.selectServices')"
            @click="mobileScopeOpen = !mobileScopeOpen"
          >
            <span aria-hidden="true">{{ mobileScopeOpen ? '▴' : '▾' }}</span>
          </button>
        </div>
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
      <ChatScopePicker v-else :model-value="selectedServiceIds" @update:model-value="updateScope" :services="activeServices" :limit="MAX_SERVICE_SELECTION" />

      <Teleport defer :to="mobileHistoryHost" :disabled="!narrowScreen">
        <ChatSessionList :revision="revision" :current="loadedId" />
      </Teleport>
    </aside>

    <div class="chat-workspace">
      <div class="chat-heading">
        <div>
          <h1 id="chat-title">{{ t('chat.title') }}</h1>
          <p>{{ t('chat.description') }}</p>
        </div>
        <div class="chat-actions">
          <button v-if="narrowScreen" type="button" class="button button--ghost" aria-controls="mobile-chat-history"
            :aria-expanded="mobileHistoryOpen" @click="mobileHistoryOpen = !mobileHistoryOpen">
            {{ t('chat.sessions') }}
          </button>
          <CopyButton v-if="loadedId" :label="t('chat.share')" :text="shareUrl" />
          <button v-if="loadedId || props.sessionId" class="button button--ghost" type="button" @click="newConversation">
            {{ t('chat.newConversation') }}
          </button>
        </div>
      </div>

      <div id="mobile-chat-history" ref="mobileHistoryHost" v-show="narrowScreen && mobileHistoryOpen"></div>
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
        <TelemetryPulseGraphic variant="thinking" />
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
        <label for="architecture-question">{{ t('chat.question') }}</label>
        <textarea
          id="architecture-question"
          v-model="draftQuestion"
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
            <span v-else-if="loadingServices" class="composer-hint">{{ t('chat.loadingCatalog') }}</span>
            <button v-else-if="servicesError" class="text-button" type="button" @click="loadServices">{{ t('common.tryAgain') }}</button>
            <button v-else-if="activeServices.length" class="text-button" type="button" @click="chooseServices">{{ t('chat.selectServices') }}</button>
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
