<script setup lang="ts">
import { computed, ref } from 'vue'
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import type { ConversationMessage, Evidence } from '@/api/types'
import { useI18n } from '@/i18n'
import { confidenceLabel, isSafeHttpUrl, lineRange, shortSha } from '@/lib/format'
import { pathAvailabilityMessageKey, projectionAvailabilityMessageKey } from '@/lib/projectionAvailability'
import RefusalDetails from './RefusalDetails.vue'
import CopyButton from './CopyButton.vue'
import EvidenceList from './EvidenceList.vue'
import MermaidDiagram from './MermaidDiagram.vue'

const props = defineProps<{ message: ConversationMessage }>()
const { t } = useI18n()
const panelRef = ref<HTMLElement | null>(null)
const hoveredCitation = ref<{
  rank: number
  evidence: Evidence
  left: number
  top: number
} | null>(null)

const availability = computed(() => pathAvailabilityMessageKey(props.message.pathAvailability)
  || projectionAvailabilityMessageKey(props.message.projectionAvailability))
const display = computed(() => {
  const m = props.message
  const key = m.details?.diagnostics ? null : availability.value
  if (key || m.status === 'INSUFFICIENT_DATA') return [{ text: t(key || 'chat.insufficientData'), evidenceIds: [] }]
  return m.details?.passages?.length ? m.details.passages : [{ text: m.content, evidenceIds: [] }]
})
const ranks = computed(() => new Map(props.message.evidence.map((e, i) => [e.id, i + 1])))
const evidenceById = computed(() => new Map(props.message.evidence.map(e => [e.id, e])))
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
    button.dataset.evidenceId = id
    button.textContent = '[' + rank + ']'
    button.setAttribute('aria-label', t('chat.showSource', { number: rank }))
    target.append(' ', button)
  }
  return container.innerHTML
}).join('\n'))
const copyText = computed(() => {
  const cited = new Set(display.value.flatMap(passage => passage.evidenceIds))
  const body = display.value.map(passage => [
    passage.text,
    ...passage.evidenceIds.filter(id => ranks.value.has(id)).map(id => `[${ranks.value.get(id)}]`),
  ].join(' ')).join('\n\n')
  const sources = props.message.evidence
    .filter(source => cited.has(source.id))
    .map(source => [
      `[${ranks.value.get(source.id)}] ${source.repository} · ${source.filePath}`,
      lineRange(source.startLine, source.endLine), source.commitSha,
      isSafeHttpUrl(source.url) ? source.url : '',
    ].filter(Boolean).join(' · '))
  return sources.length ? `${body}\n\n${t('evidence.title')}\n${sources.join('\n')}` : body
})
function follow(event: MouseEvent) {
  const id = (event.target as HTMLElement).closest<HTMLButtonElement>('button.chat-footnote')?.dataset.target
  if (id) {
    hoveredCitation.value = null
    document.getElementById(id)?.focus()
  }
}
function showPreview(event: Event) {
  const btn = (event.target as HTMLElement | null)?.closest<HTMLButtonElement>('button.chat-footnote')
  if (!btn || !panelRef.value) return
  const evidenceId = btn.dataset.evidenceId
  if (!evidenceId) return
  const evidence = evidenceById.value.get(evidenceId)
  const rank = ranks.value.get(evidenceId)
  if (!evidence || !rank) return
  const panelRect = panelRef.value.getBoundingClientRect()
  const btnRect = btn.getBoundingClientRect()
  const rawLeft = btnRect.left - panelRect.left + btnRect.width / 2
  const clampedLeft = Math.min(Math.max(rawLeft, 160), Math.max(160, panelRect.width - 160))
  const top = btnRect.top - panelRect.top
  hoveredCitation.value = { rank, evidence, left: clampedLeft, top }
}
function hidePreview(event: Event) {
  const related = (event as MouseEvent | FocusEvent).relatedTarget as HTMLElement | null
  if (related?.closest?.('button.chat-footnote')) return
  hoveredCitation.value = null
}
</script>
<template>
  <article ref="panelRef" class="answer-panel">
    <header class="answer-panel__header">
      <h2>{{ t('chat.answer') }}</h2>
      <div class="answer-badges">
        <span class="mode-badge">{{ message.mode === 'DIRECT' ? t('chat.directFact') : t('chat.groundedExplanation') }}</span>
        <span v-if="message.status === 'INSUFFICIENT_DATA'" class="mode-badge mode-badge--warning">{{ t('chat.insufficientDataBadge') }}</span>
        <CopyButton :label="t('chat.copyAnswer')" :text="copyText" />
      </div>
    </header>
    <div
      class="answer-text chat-markdown"
      :class="{ 'answer-text--refusal': message.status === 'INSUFFICIENT_DATA' }"
      @click="follow"
      @mouseover="showPreview"
      @mouseout="hidePreview"
      @focusin="showPreview"
      @focusout="hidePreview"
      v-html="html"
    ></div>
    <div
      v-if="hoveredCitation"
      class="tufte-footnote-card"
      role="tooltip"
      :style="{ left: `${hoveredCitation.left}px`, top: `${hoveredCitation.top}px` }"
    >
      <div class="tufte-footnote-card__head">
        <span class="tufte-footnote-card__badge">#{{ hoveredCitation.rank }}</span>
        <span class="tufte-footnote-card__repo">{{ hoveredCitation.evidence.repository }}</span>
      </div>
      <code class="tufte-footnote-card__path">{{ hoveredCitation.evidence.filePath }}</code>
      <div class="tufte-footnote-card__meta">
        <span>{{ lineRange(hoveredCitation.evidence.startLine, hoveredCitation.evidence.endLine) }}</span>
        <span>{{ shortSha(hoveredCitation.evidence.commitSha) }}</span>
        <span>{{ confidenceLabel(hoveredCitation.evidence.confidence) }}</span>
      </div>
    </div>
    <RefusalDetails v-if="message.status === 'INSUFFICIENT_DATA' && message.details?.diagnostics"
      :diagnostics="message.details.diagnostics" :availability="availability" />
    <EvidenceList :evidence="message.evidence" :anchor-prefix="'source-' + message.id" />
    <MermaidDiagram v-if="message.details?.diagram" :diagram="message.details.diagram" />
  </article>
</template>
