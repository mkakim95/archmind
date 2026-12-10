<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from '@/i18n'
import { exportDiagram, type DiagramFormat } from '@/lib/diagramExport'

const props = defineProps<{ source: string; ready: boolean }>()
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
  if (!props.ready || !viewport.value) return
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

async function save(format: DiagramFormat) {
  exportFailed.value = false
  exporting.value = true
  try {
    await exportDiagram(format, props.source, viewport.value?.querySelector('svg'))
  } catch {
    exportFailed.value = true
  } finally {
    exporting.value = false
  }
}
</script>

<template>
  <div class="map-tools">
    <div role="group" :aria-label="t('map.navigation')">
      <button type="button" :aria-label="t('map.zoomOut')" :disabled="!ready || zoom <= .25" @click="scale(.8)">−</button>
      <output>{{ Math.round(zoom * 100) }}%</output>
      <button type="button" :aria-label="t('map.zoomIn')" :disabled="!ready || zoom >= 8" @click="scale(1.25)">+</button>
      <button type="button" :disabled="!ready" @click="fit">{{ t('map.fit') }}</button>
    </div>
    <div role="group" :aria-label="t('map.export')">
      <span>{{ t('map.export') }}</span>
      <button v-for="(label, format) in formats" :key="format" type="button"
        :disabled="exporting || (format !== 'mmd' && !ready)" @click="save(format)">{{ label }}</button>
    </div>
  </div>
  <p v-if="exportFailed" role="alert" class="inline-notice">{{ t('map.exportError') }}</p>
  <div ref="viewport" class="map-viewport" tabindex="0" role="region"
    :aria-label="t('map.navigation')" :title="t('map.panHint')"
    @wheel="wheel" @pointerdown="start" @pointermove="move" @pointerleave="!dragged && (pointer = null)"
    @pointerup="pointer = null" @pointercancel="pointer = null" @keydown="keyPan"
    @click.capture="event => { if (dragged && event.detail) event.stopPropagation() }">
    <div class="map-stage" :style="{ transform: `translate(${x}px, ${y}px) scale(${zoom})` }">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.map-tools, .map-tools > div { display: flex; align-items: center; flex-wrap: wrap; gap: .4rem; }
.map-tools { justify-content: space-between; gap: .75rem; margin: .65rem 0; }
.map-tools output, .map-tools span { font-size: .8rem; color: var(--text-soft); }
.map-tools button { padding: .35rem .65rem; border: 1px solid var(--line); border-radius: var(--radius); background: var(--panel); color: var(--text); cursor: pointer; }
.map-tools button:disabled { opacity: .5; cursor: default; }
.map-viewport { overflow: hidden; touch-action: none; user-select: none; cursor: grab; height: clamp(22rem, 58vh, 52rem); border: 1px solid var(--line); border-radius: var(--radius); background: var(--panel); }
.map-viewport:active { cursor: grabbing; }
.map-stage, .map-stage :deep(.mermaid-canvas), .map-stage :deep(.mermaid-host) { height: 100%; }
.map-stage :deep(.mermaid-host) { padding: .75rem; border: none; overflow: visible; background: transparent; }
.map-stage :deep(.mermaid-host svg) { width: 100%; height: 100%; max-width: none !important; min-width: 0; }
</style>
