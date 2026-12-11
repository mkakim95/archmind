<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'

/**
 * Mechanical odometer-style numeric readout inspired by editorial telemetry HUDs.
 * Keeps DOM text strictly equal to the formatted value by displaying outgoing digits
 * solely via CSS `::before` (`data-prev`), preserving accessibility and text assertions.
 */
const props = defineProps<{
  value: number
}>()

interface DigitSlot {
  char: string
  prev: string | null
  rolling: boolean
  cycle: number
}

const slots = ref<DigitSlot[]>(toSlots(String(props.value)))
let rollTimer: ReturnType<typeof setTimeout> | undefined

function toSlots(text: string): DigitSlot[] {
  return Array.from(text).map((char) => ({
    char,
    prev: null,
    rolling: false,
    cycle: 0,
  }))
}

watch(
  () => props.value,
  (next, prev) => {
    const nextText = String(next)
    const prevText = String(prev)
    if (nextText === prevText) return

    const nextChars = Array.from(nextText)
    const prevChars = Array.from(prevText)
    const padOffset = nextChars.length - prevChars.length

    slots.value = nextChars.map((char, index) => {
      const oldChar = prevChars[index - padOffset] ?? null
      const changed = oldChar !== char
      return {
        char,
        prev: changed ? oldChar : null,
        rolling: changed,
        cycle: (slots.value[index]?.cycle ?? 0) + (changed ? 1 : 0),
      }
    })

    if (rollTimer !== undefined) clearTimeout(rollTimer)
    rollTimer = setTimeout(() => {
      slots.value = slots.value.map((slot) => ({
        ...slot,
        prev: null,
        rolling: false,
      }))
      rollTimer = undefined
    }, 420)
  },
)

onBeforeUnmount(() => {
  if (rollTimer !== undefined) clearTimeout(rollTimer)
})
</script>

<template>
  <span class="odometer"
    ><span
      v-for="(slot, index) in slots"
      :key="index"
      class="odometer__slot"
      :class="{ 'odometer__slot--rolling': slot.rolling }"
      :data-prev="slot.prev ?? undefined"
      ><span
        :key="slot.cycle"
        class="odometer__digit"
        :class="{ 'odometer__digit--rolling': slot.rolling }"
        >{{ slot.char }}</span
      ></span
    ></span
  >
</template>
