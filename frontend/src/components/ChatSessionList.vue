<script setup lang="ts">
import { ref, watch } from 'vue'
import { listChatSessions } from '@/api/chat'
import type { ChatSessionSummary } from '@/api/types'
import { useI18n } from '@/i18n'

const props = defineProps<{ revision: number; current?: string }>()
const { t } = useI18n()
const items = ref<ChatSessionSummary[]>([])
const busy = ref(false)
const error = ref(false)
const more = ref(false)
let offset = 0
let version = 0
const pageSize = 30

async function load(reset: boolean) {
  const token = ++version
  if (reset) offset = 0
  busy.value = true
  error.value = false
  try {
    const page = await listChatSessions(offset, pageSize)
    if (token !== version) return
    const combined = reset ? page : [...items.value, ...page]
    items.value = [...new Map(combined.map(s => [s.sessionId, s])).values()]
    offset += page.length
    more.value = page.length === pageSize
  } catch {
    if (token === version) error.value = true
  } finally {
    if (token === version) busy.value = false
  }
}

watch(() => props.revision, () => load(true), { immediate: true })
</script>
<template>
  <nav class="chat-sessions" :aria-label="t('chat.sessions')" :aria-busy="busy">
    <h2>{{ t('chat.sessions') }}</h2>
    <RouterLink v-for="s in items" :key="s.sessionId"
      :to="{ name: 'chat', params: { sessionId: s.sessionId } }"
      :aria-current="current === s.sessionId ? 'page' : undefined">
      {{ s.title || t('chat.title') }}
    </RouterLink>
    <p v-if="error" role="alert">{{ t('chat.sessionsError') }}
      <button type="button" class="text-button" @click="load(offset === 0)">{{ t('common.tryAgain') }}</button>
    </p>
    <p v-else-if="!busy && !items.length">{{ t('chat.noSessions') }}</p>
    <button v-if="more && !error" type="button" class="text-button" :disabled="busy" @click="load(false)">
      {{ t('chat.moreSessions') }}
    </button>
  </nav>
</template>
