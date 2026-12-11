<template>
  <svg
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
  .telemetry-thinking__scan,
  .telemetry-thinking__dot--tip {
    animation: none !important;
  }
}
</style>
