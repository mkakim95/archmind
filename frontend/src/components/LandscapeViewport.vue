<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import type { VerifiedDiagram } from '@/api/types'
import MermaidCanvas from '@/components/MermaidCanvas.vue'
import type { DiagramSelection } from '@/lib/diagramSelection'
import { useI18n } from '@/i18n'
import { exportDiagram, type DiagramFormat } from '@/lib/diagramExport'

const props = defineProps<{ diagram: VerifiedDiagram }>()
const selection = defineModel<DiagramSelection | null>('selection', { default: null })
const ready = ref(false)
const exportMenu = ref<HTMLDetailsElement>()
const { t } = useI18n()
const viewport = ref<HTMLElement>()
const zoom = ref(1)
const x = ref(0)
const y = ref(0)
const exporting = ref(false)
const exportFailed = ref(false)
const formats = { svg: 'SVG', png: 'PNG', mmd: 'Mermaid' } as const
let pointer: { id: number; originX: number; originY: number; startX: number; startY: number } | null = null
let dragged = false

function fit() {
  zoom.value = 1
  x.value = y.value = 0
}

function scale(factor: number, anchorX = 0, anchorY = 0) {
  const next = Math.min(8, Math.max(.25, zoom.value * factor))
  const ratio = next / zoom.value
  x.value = anchorX + (x.value - anchorX) * ratio
  y.value = anchorY + (y.value - anchorY) * ratio
  zoom.value = next
}

function wheel(event: WheelEvent) {
  if (!ready.value || !viewport.value) return
  event.preventDefault()
  const rect = viewport.value.getBoundingClientRect()
  scale(event.deltaY < 0 ? 1.15 : 1 / 1.15,
    event.clientX - rect.left - rect.width / 2, event.clientY - rect.top - rect.height / 2)
}

function start(event: PointerEvent) {
  if (!event.isPrimary || event.button !== 0) return
  dragged = false
  pointer = { id: event.pointerId, originX: x.value, originY: y.value, startX: event.clientX, startY: event.clientY }
}

function move(event: PointerEvent) {
  if (!pointer || pointer.id !== event.pointerId) return
  const dx = event.clientX - pointer.startX
  const dy = event.clientY - pointer.startY
  if (!dragged && Math.hypot(dx, dy) < 4) return
  dragged = true
  viewport.value?.setPointerCapture(event.pointerId)
  x.value = pointer.originX + dx
  y.value = pointer.originY + dy
}

function keyPan(event: KeyboardEvent) {
  const offsets: Record<string, [number, number]> = {
    ArrowLeft: [48, 0], ArrowRight: [-48, 0], ArrowUp: [0, 48], ArrowDown: [0, -48],
  }
  const offset = offsets[event.key]
  if (!offset) return
  event.preventDefault()
  x.value += offset[0]
  y.value += offset[1]
}

function dismissExport(event: Event) {
  const menu = exportMenu.value
  if (menu?.open && !menu.contains(event.target as Node)) menu.open = false
}

onMounted(() => {
  document.addEventListener('pointerdown', dismissExport)
  document.addEventListener('focusin', dismissExport)
})
onUnmounted(() => {
  document.removeEventListener('pointerdown', dismissExport)
  document.removeEventListener('focusin', dismissExport)
})

function closeExport() {
  if (!exportMenu.value) return
  exportMenu.value.open = false
  exportMenu.value.querySelector('summary')?.focus()
}

async function save(format: DiagramFormat) {
  closeExport()
  exportFailed.value = false
  exporting.value = true
  try {
    await exportDiagram(format, props.diagram.mermaid, viewport.value?.querySelector('svg'))
  } catch {
    exportFailed.value = true
  } finally {
    exporting.value = false
  }
}
</script>

<template>
  <div class="map-tools">
    <div class="map-stats">
      {{ t('diagram.nodes', { count: diagram.nodes.length }) }}
      <span aria-hidden="true">·</span>
      {{ t('map.links', { count: diagram.links.length }) }}
    </div>
    <div class="map-zoom" role="group" :aria-label="t('map.navigation')">
      <button type="button" :aria-label="t('map.zoomOut')" :disabled="!ready || zoom <= .25" @click="scale(.8)">−</button>
      <output>{{ Math.round(zoom * 100) }}%</output>
      <button type="button" :aria-label="t('map.zoomIn')" :disabled="!ready || zoom >= 8" @click="scale(1.25)">+</button>
      <button type="button" :disabled="!ready" @click="fit">{{ t('map.fit') }}</button>
    </div>
    <details ref="exportMenu" class="map-export" @keydown.esc.stop.prevent="closeExport">
      <summary :aria-label="t('map.export')" :title="t('map.export')">
        <svg viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
          <path d="M10 2v10m-4-4 4 4 4-4M3 12v5h14v-5"/>
        </svg>
        <span>{{ t('map.export') }}</span>
      </summary>
      <div>
        <button v-for="(label, format) in formats" :key="format" type="button"
          :disabled="exporting || (format !== 'mmd' && !ready)" @click="save(format)">{{ label }}</button>
      </div>
    </details>
  </div>
  <p v-if="diagram.truncated" class="inline-notice">{{ t('diagram.capped') }}</p>
  <p v-if="exportFailed" role="alert" class="inline-notice">{{ t('map.exportError') }}</p>
  <div ref="viewport" class="map-viewport" tabindex="0" role="region"
    :aria-label="t('map.navigation')" :title="t('map.panHint')"
    @wheel="wheel" @pointerdown="start" @pointermove="move" @pointerleave="!dragged && (pointer = null)"
    @pointerup="pointer = null" @pointercancel="pointer = null" @keydown="keyPan"
    @click.capture="event => { if (dragged && event.detail) event.stopPropagation() }">
    <div class="map-stage" :style="{ transform: `translate(${x}px, ${y}px) scale(${zoom})` }">
      <MermaidCanvas
        v-model:selection="selection"
        :source="diagram.mermaid"
        :ariaLabel="t('diagram.aria', { type: diagram.type.toLowerCase() })"
        :nodes="diagram.nodes"
        :edges="diagram.edges"
        :links="diagram.links"
        @ready="ready = $event"
      />
    </div>
  </div>
  <div class="map-legend">
    <span class="map-legend__item"><i class="map-legend__swatch map-legend__swatch--service"></i>{{ t('facts.service') }}</span>
    <span class="map-legend__item"><i class="map-legend__swatch map-legend__swatch--endpoint"></i>API</span>
    <span class="map-legend__item"><i class="map-legend__swatch map-legend__swatch--channel"></i>{{ t('map.event') }}</span>
    <span class="map-legend__item"><i class="map-legend__swatch map-legend__swatch--datastore"></i>{{ t('map.store') }}</span>
  </div>
  <p class="map-hint">{{ t('diagram.selectHint') }}</p>
</template>

<style scoped>
.map-tools, .map-zoom, .map-export summary { display: flex; align-items: center; }
.map-tools { gap: .65rem; justify-content: space-between; padding: .8rem 1rem; }
.map-stats { margin-right: auto; color: var(--text-muted); font-size: .84rem; }
.map-stats span { margin-inline: .35rem; }
.map-zoom, .map-export summary, .map-export > div {
  background: var(--panel); border: 1px solid var(--line-strong); border-radius: var(--radius);
}
.map-tools button, .map-export summary {
  min-height: 2.15rem; padding: 0 .75rem; font: 600 .82rem var(--font-sans); color: var(--text);
  cursor: pointer; transition: background var(--transition), color var(--transition);
}
.map-tools button { border: 0; background: transparent; border-radius: inherit; }
.map-tools button:not(:disabled):hover, .map-export summary:hover, .map-export[open] summary {
  color: var(--accent); background: var(--accent-soft);
}
.map-tools button:disabled { opacity: .45; cursor: default; }
.map-zoom button[aria-label] { font-size: 1.15rem; width: 2.2rem; padding: 0; }
.map-zoom output { min-width: 3rem; text-align: center; font: .8rem var(--font-mono); }
.map-zoom button:last-child { border-left: 1px solid var(--line); border-top-left-radius: 0; border-bottom-left-radius: 0; }
.map-export { position: relative; }
.map-export summary { gap: .4rem; list-style: none; min-height: calc(2.15rem + 2px); }
.map-export summary::-webkit-details-marker { display: none; }
.map-export > div {
  position: absolute; right: 0; z-index: 2; top: calc(100% + .35rem);
  display: grid; min-width: 9rem; padding: .3rem; box-shadow: var(--shadow-lg);
}
.map-export button { text-align: left; }
.map-viewport {
  overflow: hidden; touch-action: none; user-select: none; cursor: grab;
  height: clamp(22rem, 52vh, 42rem); border-block: 1px solid var(--line);
  background-color: var(--bg-raised);
  background-image: radial-gradient(color-mix(in srgb, var(--ink) 13%, transparent) .8px, transparent .9px);
  background-size: 18px 18px;
}
.map-viewport:focus-visible { outline-offset: -2px; }
.map-viewport:active { cursor: grabbing; }
.map-stage, .map-stage :deep(.mermaid-canvas), .map-stage :deep(.mermaid-host) { height: 100%; }
.map-stage :deep(.mermaid-host) { padding: .75rem; border: none; overflow: visible; background: transparent; background-image: none; }
.map-stage :deep(.mermaid-host svg) { width: 100%; height: 100%; max-width: none !important; min-width: 0; animation: none; }
.map-stage :deep(.edgeLabel) { pointer-events: none; }
.map-stage :deep(.edgeLabel rect.background) { fill: var(--bg-raised) !important; opacity: 1 !important; }
.map-legend { display: flex; flex-wrap: wrap; gap: .5rem 1.1rem; align-items: center; padding: .9rem 1rem 0; font-size: .82rem; }
.map-hint { margin: .45rem 1rem .9rem; color: var(--text-muted); font-size: .82rem; }
.map-legend__item { display: inline-flex; align-items: center; gap: .38rem; }
.map-legend__swatch { display: inline-block; width: .72rem; height: .72rem; border: 1.5px solid; border-radius: 2px; }
.map-legend__swatch--service { background: var(--diagram-service-bg); border-color: var(--diagram-service-line); }
.map-legend__swatch--endpoint { background: var(--diagram-endpoint-bg); border-color: var(--diagram-endpoint-line); border-radius: 999px; }
.map-legend__swatch--channel { background: var(--diagram-channel-bg); border-color: var(--diagram-channel-line); transform: rotate(45deg) scale(0.82); }
.map-legend__swatch--datastore { background: var(--diagram-datastore-bg); border-color: var(--diagram-datastore-line); }
@media (max-width: 545px), (min-width: 921px) and (max-width: 980px) {
  .map-stats { display: none; }
}
@media (max-width: 520px) {
  .map-tools { gap: .35rem; padding: .6rem; flex-wrap: wrap; }
  .map-tools button, .map-export summary { padding-inline: .55rem; min-height: 2.5rem; }
  .map-legend {
    display: grid; grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: .45rem .85rem; padding: .8rem .75rem 0; font-size: .78rem;
  }
  .map-hint { margin-inline: .75rem; }
  .map-stage :deep(.mermaid-host) { padding: .35rem; }
  .map-viewport { height: clamp(14rem, 32svh, 24rem); }
}
@media (max-width: 380px) {
  .map-export summary span { display: none; }
  .map-export summary { width: 2.5rem; justify-content: center; }
  .map-zoom output { min-width: 2.4rem; }
}
</style>
