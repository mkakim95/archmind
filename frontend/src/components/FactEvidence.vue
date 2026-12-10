<script setup lang="ts">
import type { Evidence } from '@/api/types'
import { useI18n } from '@/i18n'
import { isSafeHttpUrl, lineRange, shortSha } from '@/lib/format'

defineProps<{
  evidence: Evidence[]
}>()

const { t } = useI18n()
</script>

<template>
  <details v-if="evidence.length" class="fact-evidence">
    <summary>{{ t('architecture.sources', { count: evidence.length }) }}</summary>
    <ul class="fact-evidence__list">
      <li v-for="item in evidence" :key="item.id">
        <code>{{ item.filePath }}</code>
        <span class="fact-evidence__meta">
          {{ lineRange(item.startLine, item.endLine) }} ·
          <span :title="item.commitSha">{{ shortSha(item.commitSha) }}</span>
          <template v-if="item.analyzer"> · {{ item.analyzer }}</template>
        </span>
        <a
          v-if="isSafeHttpUrl(item.url)"
          :href="item.url"
          target="_blank"
          rel="noopener noreferrer"
        >
          {{ t('evidence.openSource') }}
          <span aria-hidden="true">↗</span>
        </a>
      </li>
    </ul>
  </details>
  <span v-else class="fact-evidence fact-evidence--none">
    {{ t('architecture.noSources') }}
  </span>
</template>
