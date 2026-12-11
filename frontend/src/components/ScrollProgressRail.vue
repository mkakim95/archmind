<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'

interface RailNode {
  id: string
  label: string
  ratio: number
}

const route = useRoute()
const scrollProgress = ref(0)
const hasScroll = ref(false)
const nodes = ref<RailNode[]>([])
const activeIndex = ref(0)

let rafId = 0
let observer: MutationObserver | null = null
let scanTimer: ReturnType<typeof setTimeout> | undefined

const RAIL_HEIGHT = 180
const PAD = 10

function nodeY(ratio: number): number {
  return PAD + ratio * (RAIL_HEIGHT - PAD * 2)
}

function measureScroll() {
  rafId = 0
  if (typeof window === 'undefined' || typeof document === 'undefined') return
  const doc = document.documentElement
  const scrollable = doc.scrollHeight - window.innerHeight
  hasScroll.value = scrollable > 120
  const progress = scrollable > 0 ? Math.min(1, Math.max(0, window.scrollY / scrollable)) : 0
  scrollProgress.value = progress

  if (!nodes.value.length) return
  let current = 0
  const triggerLine = window.scrollY + window.innerHeight * 0.28
  nodes.value.forEach((node, index) => {
    const el = document.getElementById(node.id)
    if (!el) return
    const top = el.getBoundingClientRect().top + window.scrollY
    if (top <= triggerLine) current = index
  })
  activeIndex.value = current
}

function scheduleMeasure() {
  if (typeof window === 'undefined' || rafId) return
  rafId = window.requestAnimationFrame(measureScroll)
}

function scanSections() {
  if (typeof document === 'undefined') return
  const main = document.getElementById('main-content')
  if (!main) {
    nodes.value = []
    return
  }

  const headings = Array.from(
    main.querySelectorAll<HTMLElement>('h1[id], h2[id], h3[id]'),
  ).filter((el) => el.textContent?.trim() && el.offsetParent !== null)

  if (headings.length < 2) {
    nodes.value = []
    scheduleMeasure()
    return
  }

  const totalHeight = Math.max(1, document.documentElement.scrollHeight)
  const unique = headings.slice(0, 7)
  nodes.value = unique.map((el, index) => {
    const top = el.getBoundingClientRect().top + window.scrollY
    const fallbackRatio = unique.length > 1 ? index / (unique.length - 1) : 0
    const rawRatio = Math.min(1, Math.max(0, top / totalHeight))
    return {
      id: el.id,
      label: el.textContent?.trim() ?? '',
      ratio: Number.isFinite(rawRatio) && totalHeight > 600 ? rawRatio : fallbackRatio,
    }
  })
  scheduleMeasure()
}

function scheduleScan() {
  if (scanTimer !== undefined) clearTimeout(scanTimer)
  scanTimer = setTimeout(() => {
    scanTimer = undefined
    scanSections()
  }, 120)
}

function jumpTo(id: string) {
  const el = document.getElementById(id)
  if (!el) return
  el.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

onMounted(() => {
  if (typeof window === 'undefined') return
  window.addEventListener('scroll', scheduleMeasure, { passive: true })
  window.addEventListener('resize', scheduleScan, { passive: true })
  const main = document.getElementById('main-content')
  if (main && typeof MutationObserver !== 'undefined') {
    observer = new MutationObserver(scheduleScan)
    observer.observe(main, { childList: true, subtree: true })
  }
  void nextTick(scheduleScan)
})

watch(
  () => route.fullPath,
  () => {
    scrollProgress.value = 0
    activeIndex.value = 0
    void nextTick(scheduleScan)
  },
)

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') {
    window.removeEventListener('scroll', scheduleMeasure)
    window.removeEventListener('resize', scheduleScan)
    if (rafId) window.cancelAnimationFrame(rafId)
  }
  if (scanTimer !== undefined) clearTimeout(scanTimer)
  observer?.disconnect()
})
</script>

<template>
  <div v-if="hasScroll" class="scroll-hairline" aria-hidden="true">
    <div
      class="scroll-hairline__bar"
      :style="{ transform: `scaleX(${scrollProgress})` }"
    ></div>
  </div>

  <aside
    v-if="hasScroll && nodes.length >= 2"
    class="metro-rail"
    aria-hidden="true"
  >
    <svg
      class="metro-rail__svg"
      :height="RAIL_HEIGHT"
      :viewBox="`0 0 18 ${RAIL_HEIGHT}`"
      fill="none"
    >
      <line
        class="metro-rail__track"
        x1="9"
        :y1="PAD"
        x2="9"
        :y2="RAIL_HEIGHT - PAD"
      />
      <line
        class="metro-rail__fill"
        x1="9"
        :y1="PAD"
        x2="9"
        :y2="RAIL_HEIGHT - PAD"
        :stroke-dasharray="RAIL_HEIGHT - PAD * 2"
        :stroke-dashoffset="(RAIL_HEIGHT - PAD * 2) * (1 - scrollProgress)"
      />
      <circle
        v-for="(node, index) in nodes"
        :key="node.id"
        class="metro-rail__node"
        :class="{
          'metro-rail__node--passed': index < activeIndex,
          'metro-rail__node--active': index === activeIndex,
        }"
        cx="9"
        :cy="nodeY(node.ratio)"
        :r="index === activeIndex ? 4.5 : 3.4"
        @click="jumpTo(node.id)"
      />
    </svg>
    <ul class="metro-rail__labels">
      <li v-for="(node, index) in nodes" :key="node.id">
        <button
          type="button"
          class="metro-rail__btn"
          :class="{ 'metro-rail__btn--active': index === activeIndex }"
          tabindex="-1"
          @click="jumpTo(node.id)"
        >
          {{ node.label }}
        </button>
      </li>
    </ul>
  </aside>
</template>
