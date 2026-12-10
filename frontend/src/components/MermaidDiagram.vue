<script setup lang="ts">
import { computed, ref, useId } from 'vue'
import type { VerifiedDiagram } from '@/api/types'
import LandscapeViewport from '@/components/LandscapeViewport.vue'
import EvidenceList from '@/components/EvidenceList.vue'
import MermaidCanvas from '@/components/MermaidCanvas.vue'
import { useI18n } from '@/i18n'
import { evidenceFor } from '@/lib/architecture'
import type { DiagramSelection } from '@/lib/diagramSelection'

const props = defineProps<{
  explore?: boolean
  diagram: VerifiedDiagram
}>()

const ready = ref(false)
const headingId = useId()
const { t } = useI18n()
const selection = ref<DiagramSelection | null>(null)
const ariaLabel = computed(() =>
  t('diagram.aria', { type: props.diagram.type.toLowerCase() }),
)
const selectedEvidence = computed(() =>
  evidenceFor(props.diagram, selection.value?.evidenceIds ?? []),
)
</script>

<template>
  <section class="diagram-panel" :aria-labelledby="headingId">
    <div class="section-heading section-heading--compact">
      <h3 :id="headingId">{{ t('diagram.title') }}</h3>
      <span class="count-pill">{{ t('diagram.nodes', { count: diagram.nodes.length }) }}</span>
    </div>
    <p v-if="diagram.truncated" class="inline-notice">
      {{ t('diagram.capped') }}
    </p>
    <component :is="explore ? LandscapeViewport : 'div'" v-bind="explore ? { source: diagram.mermaid, ready } : {}">
      <MermaidCanvas
        v-model:selection="selection"
        :source="diagram.mermaid"
        :ariaLabel="ariaLabel"
        :errorHint="explore ? undefined : t('diagram.answerStillAvailable')"
        @ready="ready = $event"
        :nodes="diagram.nodes"
        :edges="diagram.edges"
        :links="diagram.links"
      />
    </component>
    <p class="architecture-page__hint">{{ t('diagram.selectHint') }}</p>

    <section v-if="selection" class="diagram-selection" aria-live="polite">
      <div class="section-heading section-heading--compact">
        <h4>{{ t('diagram.selectionTitle', { label: selection.label }) }}</h4>
        <button type="button" class="text-button" @click="selection = null">
          {{ t('diagram.clearSelection') }}
        </button>
      </div>
      <EvidenceList v-if="selectedEvidence.length" :evidence="selectedEvidence" />
      <p v-else class="inline-notice">{{ t('diagram.selectionEmpty') }}</p>
    </section>
  </section>
</template>
