<script setup lang="ts">
import { useId } from 'vue'

/**
 * Editorial SVG telemetry visual inspired by ai-2027.com's clipPath-unveiled curves
 * and proportional unit-square matrices. Purely decorative (aria-hidden) and completely
 * domain-agnostic.
 */
defineProps<{
  variant: 'login' | 'thinking'
}>()

const clipId = `telemetry-clip-${useId()}`
</script>

<template>
  <figure
    v-if="variant === 'login'"
    class="telemetry-figure telemetry-figure--login"
    aria-hidden="true"
  >
    <div class="telemetry-figure__header">
      <span class="telemetry-figure__pill">GRAPH · EVIDENCE · TRACE</span>
      <span class="telemetry-figure__scale">01 — N</span>
    </div>

    <svg class="telemetry-figure__svg" viewBox="0 0 460 220" fill="none">
      <defs>
        <clipPath :id="clipId">
          <rect class="telemetry-clip-rect" x="0" y="0" width="460" height="220" />
        </clipPath>
      </defs>

      <!-- Coordinate hairlines -->
      <g class="telemetry-grid">
        <line x1="20" y1="42" x2="440" y2="42" />
        <line x1="20" y1="98" x2="440" y2="98" />
        <line x1="20" y1="154" x2="440" y2="154" />
        <line x1="20" y1="196" x2="440" y2="196" class="telemetry-axis" />
        <line x1="125" y1="22" x2="125" y2="196" stroke-dasharray="2 4" />
        <line x1="230" y1="22" x2="230" y2="196" stroke-dasharray="2 4" />
        <line x1="335" y1="22" x2="335" y2="196" stroke-dasharray="2 4" />
      </g>

      <!-- Multi-track Bezier curves unveiled via clipPath -->
      <g :clip-path="`url(#${clipId})`">
        <path
          class="telemetry-curve telemetry-curve--muted"
          d="M 20 176 C 110 172, 190 158, 285 128 C 350 108, 398 86, 438 66"
        />
        <path
          class="telemetry-curve telemetry-curve--ink"
          d="M 20 162 C 115 154, 185 138, 270 100 C 335 72, 392 48, 438 30"
        />
        <path
          class="telemetry-curve telemetry-curve--accent"
          d="M 20 184 C 125 182, 200 148, 275 112 C 338 82, 390 58, 438 42"
        />
      </g>

      <!-- Traveling signal pulses along the verified curves -->
      <circle class="telemetry-packet telemetry-packet--accent" r="3.5">
        <animateMotion
          dur="4.6s"
          repeatCount="indefinite"
          path="M 20 184 C 125 182, 200 148, 275 112 C 338 82, 390 58, 438 42"
        />
      </circle>
      <circle class="telemetry-packet telemetry-packet--ink" r="2.8">
        <animateMotion
          dur="6.2s"
          begin="1.2s"
          repeatCount="indefinite"
          path="M 20 162 C 115 154, 185 138, 270 100 C 335 72, 392 48, 438 30"
        />
      </circle>

      <!-- Architectural milestone nodes -->
      <g class="telemetry-nodes">
        <circle cx="125" cy="148" r="4" class="telemetry-node" />
        <circle cx="230" cy="128" r="4.5" class="telemetry-node telemetry-node--accent" />
        <circle cx="335" cy="72" r="4" class="telemetry-node" />
        <circle cx="438" cy="42" r="5" class="telemetry-node telemetry-node--accent telemetry-node--pulse" />
      </g>

      <!-- Micro monospace ticks -->
      <g class="telemetry-labels">
        <text x="20" y="212">SOURCE</text>
        <text x="125" y="212" text-anchor="middle">PARSE</text>
        <text x="230" y="212" text-anchor="middle">RELATIONS</text>
        <text x="335" y="212" text-anchor="middle">PROVENANCE</text>
        <text x="440" y="212" text-anchor="end">VERIFIED</text>
      </g>
    </svg>

    <div class="telemetry-figure__matrix">
      <div class="telemetry-figure__group">
        <span>INDEXED</span>
        <div class="telemetry-figure__dots">
          <i v-for="n in 8" :key="'i' + n" class="dot dot--ink"></i>
        </div>
      </div>
      <div class="telemetry-figure__group">
        <span>GROUNDED</span>
        <div class="telemetry-figure__dots">
          <i v-for="n in 6" :key="'g' + n" class="dot dot--accent"></i>
        </div>
      </div>
      <div class="telemetry-figure__group">
        <span>TRACED</span>
        <div class="telemetry-figure__dots">
          <i v-for="n in 10" :key="'t' + n" class="dot dot--hollow"></i>
        </div>
      </div>
    </div>
  </figure>

  <svg
    v-else
    class="telemetry-thinking-svg"
    viewBox="0 0 84 32"
    fill="none"
    aria-hidden="true"
  >
    <line x1="2" y1="26" x2="82" y2="26" class="telemetry-thinking__axis" />
    <path
      class="telemetry-thinking__track"
      d="M 4 24 C 20 22, 32 18, 46 12 C 60 6, 70 5, 80 4"
    />
    <path
      class="telemetry-thinking__scan"
      d="M 4 24 C 20 22, 32 18, 46 12 C 60 6, 70 5, 80 4"
    />
    <circle cx="4" cy="24" r="2.2" class="telemetry-thinking__dot" />
    <circle cx="46" cy="12" r="2.4" class="telemetry-thinking__dot telemetry-thinking__dot--mid" />
    <circle cx="80" cy="4" r="2.6" class="telemetry-thinking__dot telemetry-thinking__dot--tip" />
  </svg>
</template>

<style scoped>
.telemetry-figure {
  margin: 0;
  padding: 1.15rem 1.25rem 1rem;
  border: 1.5px solid var(--line-frame);
  border-radius: var(--radius);
  background: var(--panel);
  box-shadow: 5px 5px 0 var(--editorial-shadow);
}

.telemetry-figure__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
  margin-bottom: 0.5rem;
}

.telemetry-figure__pill {
  padding: 0.22rem 0.55rem;
  border-radius: var(--radius-sm);
  color: var(--ink-inv);
  background: var(--ink);
  font-family: var(--font-mono);
  font-size: 0.66rem;
  font-weight: 600;
  letter-spacing: 0.09em;
}

.telemetry-figure__scale {
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: 0.68rem;
  letter-spacing: 0.08em;
}

.telemetry-figure__svg {
  display: block;
  width: 100%;
  height: auto;
}

.telemetry-grid line {
  stroke: var(--line);
  stroke-width: 1;
}

.telemetry-axis {
  stroke: var(--line-frame) !important;
  stroke-width: 1.2 !important;
}

.telemetry-clip-rect {
  animation: telemetry-unveil 1.35s cubic-bezier(0.22, 1, 0.36, 1) both;
}

@keyframes telemetry-unveil {
  from {
    width: 0;
  }
  to {
    width: 460px;
  }
}

.telemetry-curve {
  stroke-linecap: round;
  fill: none;
}

.telemetry-curve--muted {
  stroke: var(--line-strong);
  stroke-width: 1.2;
  opacity: 0.45;
}

.telemetry-curve--ink {
  stroke: var(--ink);
  stroke-width: 1.75;
}

.telemetry-curve--accent {
  stroke: var(--accent);
  stroke-width: 2.3;
}

.telemetry-packet--accent {
  fill: var(--accent);
}

.telemetry-packet--ink {
  fill: var(--ink);
}

.telemetry-node {
  fill: var(--bg);
  stroke: var(--ink);
  stroke-width: 1.6;
}

.telemetry-node--accent {
  fill: var(--accent);
  stroke: var(--ink);
}

.telemetry-node--pulse {
  transform-box: fill-box;
  transform-origin: center;
  animation: node-breathe 2.4s ease-in-out infinite;
}

@keyframes node-breathe {
  0%, 100% {
    transform: scale(0.92);
    opacity: 0.82;
  }
  50% {
    transform: scale(1.22);
    opacity: 1;
  }
}

.telemetry-labels text {
  fill: var(--text-muted);
  font-family: var(--font-mono);
  font-size: 8.5px;
  letter-spacing: 0.08em;
}

.telemetry-figure__matrix {
  display: flex;
  flex-wrap: wrap;
  gap: 0.85rem 1.35rem;
  align-items: center;
  justify-content: space-between;
  margin-top: 0.7rem;
  padding-top: 0.75rem;
  border-top: 1px solid var(--line);
}

.telemetry-figure__group {
  display: grid;
  gap: 0.32rem;
}

.telemetry-figure__group span {
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: 0.62rem;
  letter-spacing: 0.08em;
}

.telemetry-figure__dots {
  display: flex;
  gap: 3px;
}

.dot {
  display: block;
  width: 7px;
  height: 7px;
  border-radius: 1.5px;
  border: 1px solid var(--line-frame);
}

.dot--ink {
  background: var(--ink);
}

.dot--accent {
  border-color: var(--accent);
  background: var(--accent);
  animation: dot-wave 3.4s ease-in-out infinite;
}

.dot--accent:nth-child(2) { animation-delay: 0.25s; }
.dot--accent:nth-child(3) { animation-delay: 0.5s; }
.dot--accent:nth-child(4) { animation-delay: 0.75s; }
.dot--accent:nth-child(5) { animation-delay: 1s; }
.dot--accent:nth-child(6) { animation-delay: 1.25s; }

.dot--hollow {
  background: transparent;
  opacity: 0.55;
}

@keyframes dot-wave {
  0%, 100% {
    opacity: 0.55;
  }
  50% {
    opacity: 1;
  }
}

/* Compact thinking curve */
.telemetry-thinking-svg {
  width: 5.25rem;
  height: 2rem;
  flex: 0 0 auto;
  overflow: visible;
}

.telemetry-thinking__axis {
  stroke: var(--line-strong);
  stroke-width: 1;
  opacity: 0.45;
}

.telemetry-thinking__track {
  stroke: var(--line);
  stroke-width: 1.5;
  stroke-linecap: round;
}

.telemetry-thinking__scan {
  stroke: var(--accent);
  stroke-width: 2.2;
  stroke-linecap: round;
  stroke-dasharray: 28 70;
  animation: thinking-scan 1.45s cubic-bezier(0.4, 0, 0.2, 1) infinite;
}

@keyframes thinking-scan {
  from {
    stroke-dashoffset: 98;
  }
  to {
    stroke-dashoffset: 0;
  }
}

.telemetry-thinking__dot {
  fill: var(--bg);
  stroke: var(--ink);
  stroke-width: 1.4;
}

.telemetry-thinking__dot--mid {
  stroke: var(--accent);
}

.telemetry-thinking__dot--tip {
  fill: var(--accent);
  stroke: var(--ink);
  transform-box: fill-box;
  transform-origin: center;
  animation: node-breathe 1.45s ease-in-out infinite;
}

@media (prefers-reduced-motion: reduce) {
  .telemetry-clip-rect,
  .telemetry-node--pulse,
  .dot--accent,
  .telemetry-thinking__scan,
  .telemetry-thinking__dot--tip {
    animation: none !important;
  }
}
</style>
