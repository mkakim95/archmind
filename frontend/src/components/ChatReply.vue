<script setup lang="ts">
import { computed } from 'vue'
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import type { ConversationMessage } from '@/api/types'
import { useI18n } from '@/i18n'
import { pathAvailabilityMessageKey, projectionAvailabilityMessageKey } from '@/lib/projectionAvailability'
import RefusalDetails from './RefusalDetails.vue'
import CopyButton from './CopyButton.vue'
import EvidenceList from './EvidenceList.vue'
import MermaidDiagram from './MermaidDiagram.vue'

const props = defineProps<{ message: ConversationMessage }>()
const { t } = useI18n()
const availability = computed(() => pathAvailabilityMessageKey(props.message.pathAvailability)
  || projectionAvailabilityMessageKey(props.message.projectionAvailability))
const display = computed(() => {
  const m = props.message
  const key = m.details?.diagnostics ? null : availability.value
  if (key || m.status === 'INSUFFICIENT_DATA') return [{ text: t(key || 'chat.insufficientData'), evidenceIds: [] }]
  return m.details?.passages?.length ? m.details.passages : [{ text: m.content, evidenceIds: [] }]
})
const ranks = computed(() => new Map(props.message.evidence.map((e, i) => [e.id, i + 1])))
const html = computed(() => display.value.map(passage => {
  // No links, attributes, media or active HTML from model output. Only the
  // validated passage metadata below can create a clickable reference.
  const fragment = DOMPurify.sanitize(marked.parse(passage.text, { async: false }), {
    ALLOWED_TAGS: ['p','br','strong','em','del','code','pre','ul','ol','li','blockquote',
      'h1','h2','h3','h4','h5','h6','hr','table','thead','tbody','tr','th','td'],
    ALLOWED_ATTR: [], ALLOW_DATA_ATTR: false, ALLOW_ARIA_ATTR: false, RETURN_DOM_FRAGMENT: true,
  })
  const container = document.createElement('div')
  container.append(fragment)
  const last = container.lastElementChild
  const target = last?.matches('p,blockquote,h1,h2,h3,h4,h5,h6') ? last :
    last?.matches('ul,ol') ? last.lastElementChild ?? container : container
  for (const id of passage.evidenceIds) {
    const rank = ranks.value.get(id)
    if (!rank) continue
    const button = document.createElement('button')
    button.type = 'button'
    button.className = 'chat-footnote'
    button.dataset.target = 'source-' + props.message.id + '-' + id
    button.textContent = '[' + rank + ']'
    button.setAttribute('aria-label', t('chat.showSource', { number: rank }))
    target.append(' ', button)
  }
  return container.innerHTML
}).join('\n'))
const copyText = computed(() => display.value.map(p =>
  [p.text, ...p.evidenceIds.flatMap(id => ranks.value.has(id) ? ['[' + ranks.value.get(id) + ']'] : [])].join(' ')
).join('\n\n'))
function follow(event: MouseEvent) {
  const id = (event.target as HTMLElement).closest<HTMLButtonElement>('button.chat-footnote')?.dataset.target
  if (id) document.getElementById(id)?.focus()
}
</script>
<template>
  <article class="answer-panel">
    <header class="answer-panel__header">
      <h2>{{ t('chat.answer') }}</h2>
      <div class="answer-badges">
        <span class="mode-badge">{{ message.mode === 'DIRECT' ? t('chat.directFact') : t('chat.groundedExplanation') }}</span>
        <span v-if="message.status === 'INSUFFICIENT_DATA'" class="mode-badge mode-badge--warning">{{ t('chat.insufficientDataBadge') }}</span>
      </div>
    </header>
    <div class="answer-text chat-markdown" :class="{ 'answer-text--refusal': message.status === 'INSUFFICIENT_DATA' }"
      @click="follow" v-html="html"></div>
    <RefusalDetails v-if="message.status === 'INSUFFICIENT_DATA' && message.details?.diagnostics"
      :diagnostics="message.details.diagnostics" :availability="availability" />
    <CopyButton :label="t('chat.copyAnswer')" :text="copyText" />
    <EvidenceList :evidence="message.evidence" :anchor-prefix="'source-' + message.id" />
    <MermaidDiagram v-if="message.details?.diagram" :diagram="message.details.diagram" />
  </article>
</template>
