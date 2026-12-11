<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue'
import mermaid from 'mermaid'
import type { DiagramEdge, DiagramLink, DiagramNode } from '@/api/types'
import { useI18n } from '@/i18n'
import {
  linkEvidenceIds,
  linkLabel,
  mermaidLinkId,
  mermaidNodeId,
  relatedIds,
  renderedNodeId,
  type DiagramSelection,
} from '@/lib/diagramSelection'
import { resolvedTheme } from '@/theme'

const props = withDefaults(
  defineProps<{
    source: string
    ariaLabel: string
    errorHint?: string
    /**
     * The facts the diagram was drawn from. Supplying them makes the picture selectable: each
     * node and link is matched back to the fact it stands for, and picking one reports the
     * evidence behind it. Left out, the diagram renders as a plain image.
     *
     * `links` are what the drawing actually contains — one arrow can carry several `edges` —
     * and `edges` are read to collect the evidence behind a merged arrow.
     */
    nodes?: DiagramNode[]
    edges?: DiagramEdge[]
    links?: DiagramLink[]
  }>(),
  { nodes: () => [], edges: () => [], links: () => [] },
)

const emit = defineEmits<{ ready: [value: boolean] }>()
const selection = defineModel<DiagramSelection | null>('selection', { default: null })

const { locale, t } = useI18n()
const host = ref<HTMLElement | null>(null)
const rendering = ref(false)
const renderError = ref('')
let renderVersion = 0
const diagramId = useId()

/** Drawn elements by the stable id of the fact each one stands for. */
let drawnNodes = new Map<string, Element>()
let drawnLinks = new Map<string, { line: Element; hit: Element }>()

/**
 * Mermaid bakes colours into the SVG it returns, so it cannot inherit the
 * interface tokens through CSS. The palette is read from the live stylesheet
 * instead of being duplicated here, and the diagram re-renders whenever the
 * theme changes.
 */
function applyTheme() {
  const styles = getComputedStyle(document.documentElement)
  const token = (name: string, fallback: string) =>
    styles.getPropertyValue(name).trim() || fallback

  mermaid.initialize({
    startOnLoad: false,
    securityLevel: 'strict',
    theme: 'base',
    htmlLabels: false,
    suppressErrorRendering: true,
    themeVariables: {
      fontFamily: '"IBM Plex Sans", ui-sans-serif, system-ui, -apple-system, "Segoe UI", sans-serif',
      fontSize: '13px',
      background: token('--panel', '#fffffa'),
      primaryColor: token('--panel-soft', '#f4f3e8'),
      primaryTextColor: token('--text', '#111111'),
      primaryBorderColor: token('--line-strong', '#232320'),
      secondaryColor: token('--accent-soft', '#ecf4ee'),
      tertiaryColor: token('--bg', '#fffff8'),
      mainBkg: token('--panel-soft', '#f4f3e8'),
      nodeBorder: token('--line-strong', '#232320'),
      clusterBkg: token('--bg', '#fffff8'),
      clusterBorder: token('--line', '#d9d6c8'),
      lineColor: token('--text-muted', '#626058'),
      textColor: token('--text', '#111111'),
      edgeLabelBackground: token('--panel', '#fffffa'),
    },
    flowchart: {
      htmlLabels: false,
      useMaxWidth: true,
    },
  })
}

async function renderDiagram() {
  const currentVersion = ++renderVersion
  emit('ready', false)
  rendering.value = true
  renderError.value = ''
  applyTheme()
  await nextTick()

  try {
    if (!props.source.trim()) throw new Error('Empty diagram source')
    await mermaid.parse(props.source, { suppressErrors: false })
    const id = `archmind-verified-diagram-${diagramId}-${currentVersion}`
    const { svg } = await mermaid.render(id, props.source)
    if (currentVersion !== renderVersion || !host.value) return
    const safeSvg = verifiedSvg(svg)
    safeSvg.setAttribute('role', 'img')
    safeSvg.setAttribute('aria-label', props.ariaLabel)
    host.value.replaceChildren(safeSvg)
    makeSelectable(safeSvg)
    emit('ready', true)
  } catch {
    if (currentVersion !== renderVersion) return
    host.value?.replaceChildren()
    forgetDrawing()
    renderError.value = t('diagram.renderError')
  } finally {
    if (currentVersion === renderVersion) rendering.value = false
  }
}

function verifiedSvg(svg: string): SVGElement {
  const parsed = new DOMParser().parseFromString(svg, 'image/svg+xml')
  const root = parsed.documentElement
  if (root.localName !== 'svg' || parsed.querySelector('parsererror')) {
    throw new Error('Mermaid returned invalid SVG')
  }

  const forbidden = parsed.querySelector(
    'script, foreignObject, iframe, object, embed, audio, video, link, meta, a',
  )
  if (forbidden) throw new Error('Mermaid returned unsupported SVG content')

  for (const element of [root, ...Array.from(root.querySelectorAll('*'))]) {
    if (
      element.localName === 'style' &&
      /@import|javascript:|data:text\/html|url\s*\(\s*["']?(?!#)/i.test(element.textContent ?? '')
    ) {
      throw new Error('Mermaid returned external SVG styling')
    }
    for (const attribute of Array.from(element.attributes)) {
      const name = attribute.name.toLowerCase()
      const value = attribute.value.trim().toLowerCase()
      const externalReference =
        (name === 'href' || name === 'xlink:href') && value !== '' && !value.startsWith('#')
      if (
        name.startsWith('on') ||
        externalReference ||
        value.includes('javascript:') ||
        value.includes('data:text/html') ||
        /url\s*\(\s*["']?(?!#)/i.test(value)
      ) {
        throw new Error('Mermaid returned executable SVG content')
      }
    }
  }

  return document.importNode(root, true) as unknown as SVGElement
}

/**
 * Ties each drawn shape back to the fact it stands for. Mermaid writes the serializer's own
 * identifiers into the SVG, so the match is exact rather than positional; a shape that cannot
 * be matched is left inert instead of being wired to a guess.
 */
function makeSelectable(svg: SVGElement) {
  forgetDrawing()
  if (!props.nodes.length && !props.links.length) return

  const renderedNodes = new Map<string, Element>()
  for (const element of svg.querySelectorAll('g.node')) {
    const mermaidId = renderedNodeId(element.getAttribute('id'))
    if (mermaidId) renderedNodes.set(mermaidId, element)
  }
  const renderedLinks = new Map<string, Element>()
  for (const element of svg.querySelectorAll('path.flowchart-link')) {
    const mermaidId = element.getAttribute('id')
    if (mermaidId) renderedLinks.set(mermaidId, element)
  }

  for (const node of props.nodes) {
    const mermaidId = mermaidNodeId(node.id)
    const element = mermaidId ? renderedNodes.get(mermaidId) : undefined
    if (!element) continue
    drawnNodes.set(node.id, element)
    wire(element, t('diagram.selectNodeAria', { label: node.label }), () => ({
      kind: 'node',
      id: node.id,
      label: node.label,
      evidenceIds: node.evidenceIds,
    }))
  }

  for (const link of props.links) {
    const mermaidId = mermaidLinkId(link.id)
    const line = mermaidId ? renderedLinks.get(mermaidId) : undefined
    if (!line) continue
    const label = linkLabel(link, props.nodes)
    const evidenceIds = linkEvidenceIds(link, props.edges)
    const hit = hitArea(line)
    drawnLinks.set(link.id, { line, hit })
    wire(
      hit,
      t('diagram.selectLinkAria', { label }),
      () => ({ kind: 'link', id: link.id, label, evidenceIds }),
      line,
    )
  }

  if (selection.value && !drawnNodes.has(selection.value.id) && !drawnLinks.has(selection.value.id)) {
    selection.value = null
  }
  applySelection()
}

/**
 * A transparent, generously wide copy of a link, laid over the hairline Mermaid draws. Without
 * it a link would only be clickable on the few pixels it actually covers.
 */
function hitArea(link: Element): Element {
  const hit = document.createElementNS('http://www.w3.org/2000/svg', 'path')
  hit.setAttribute('d', link.getAttribute('d') ?? '')
  hit.setAttribute('class', 'archmind-edge-hit')
  link.parentNode?.insertBefore(hit, link.nextSibling)
  return hit
}

/**
 * `highlight` is the element that shows the focus, which for a link is the drawn line rather
 * than the invisible band over it: a browser draws its focus ring around a path's bounding box,
 * and for a diagonal line that box says nothing about where the line runs.
 */
function wire(
  element: Element,
  ariaLabel: string,
  choose: () => DiagramSelection,
  highlight: Element = element,
) {
  element.classList.add('archmind-selectable')
  element.setAttribute('role', 'button')
  element.setAttribute('tabindex', '0')
  element.setAttribute('aria-label', ariaLabel)
  element.addEventListener('focus', () => highlight.classList.add('is-focused'))
  element.addEventListener('blur', () => highlight.classList.remove('is-focused'))
  element.addEventListener('click', (event) => {
    event.stopPropagation()
    toggle(choose())
  })
  element.addEventListener('keydown', (event) => {
    const key = (event as KeyboardEvent).key
    if (key !== 'Enter' && key !== ' ') return
    event.preventDefault()
    event.stopPropagation()
    toggle(choose())
  })
}

function toggle(next: DiagramSelection) {
  const same = selection.value?.kind === next.kind && selection.value?.id === next.id
  selection.value = same ? null : next
  applySelection()
}

function clearSelection() {
  if (!selection.value) return
  selection.value = null
  applySelection()
}

/** Lights the selection and what it touches, and dims the rest. */
function applySelection() {
  const active = selection.value
  const related = relatedIds(active, props.links)

  for (const [id, element] of drawnNodes) {
    const selected = active?.kind === 'node' && active.id === id
    element.classList.toggle('is-selected', selected)
    element.classList.toggle('is-dimmed', Boolean(active) && !related.nodes.has(id))
    element.setAttribute('aria-pressed', String(selected))
  }
  for (const [id, { line, hit }] of drawnLinks) {
    const selected = active?.kind === 'link' && active.id === id
    line.classList.toggle('is-selected', selected)
    line.classList.toggle('is-dimmed', Boolean(active) && !related.links.has(id))
    hit.setAttribute('aria-pressed', String(selected))
  }
}

/**
 * Drops the references to a drawing that is gone. The listeners went with the elements the
 * render replaced, so only the lookup tables are left to clear.
 */
function forgetDrawing() {
  drawnNodes = new Map()
  drawnLinks = new Map()
}

onMounted(() => void renderDiagram())
watch([() => props.source, locale, resolvedTheme], () => void renderDiagram())
watch(selection, () => applySelection())
onBeforeUnmount(() => {
  renderVersion += 1
})

defineExpose({ clearSelection })
</script>

<template>
  <div class="mermaid-canvas">
    <div v-if="rendering" class="diagram-state" role="status">
      {{ t('diagram.rendering') }}
    </div>
    <div v-if="renderError" class="diagram-state diagram-state--error" role="alert">
      {{ renderError }}<template v-if="errorHint"> {{ errorHint }}</template>
    </div>
    <div
      ref="host"
      class="mermaid-host"
      :class="{ 'is-hidden': rendering || renderError, 'has-selection': selection !== null }"
      @click="clearSelection"
      @keydown.esc="clearSelection"
    ></div>
  </div>
</template>
