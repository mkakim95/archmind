<script setup lang="ts">
import type { FactSource } from '@/api/facts'
import { lineRange, shortSha, isSafeHttpUrl } from '@/lib/format'
defineProps<{ source: FactSource }>()
</script>
<template>
  <span class="fact-source">
    <a v-if="source.url && isSafeHttpUrl(source.url)" :href="source.url" target="_blank" rel="noopener noreferrer">
      {{ source.filePath ?? shortSha(source.commitSha) }} ↗
    </a>
    <code v-else>{{ source.filePath }}</code>
    <template v-if="source.startLine !== null && source.endLine !== null">{{ lineRange(source.startLine, source.endLine) }} · </template> <code :title="source.commitSha">{{ shortSha(source.commitSha) }}</code>
  </span>
</template>
