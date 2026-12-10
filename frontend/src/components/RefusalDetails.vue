<script setup lang="ts">
import type { RefusalDiagnostics } from '@/api/types'
import { useI18n, type MessageKey } from '@/i18n'
import { confidenceLabel, isSafeHttpUrl, lineRange, shortSha } from '@/lib/format'

defineProps<{ diagnostics: RefusalDiagnostics; availability: MessageKey | null }>()
const { t } = useI18n()
</script>

<template>
  <div class="refusal-details">
    <p>{{ t(availability ?? `chat.diagnostics.${diagnostics.reason}`,
      { percent: Number((diagnostics.minimumConfidence * 100).toFixed(2)) }) }}</p>
    <template v-if="diagnostics.indexingIssues.length">
      <p>{{ t('chat.diagnostics.indexingIssues', { count: diagnostics.selectedServiceCount }) }}</p>
      <ul>
        <li v-for="issue in diagnostics.indexingIssues" :key="issue.serviceId">
          {{ issue.name }} · <code>{{ issue.status }}</code>
        </li>
      </ul>
    </template>
    <details v-if="diagnostics.observations.length">
      <summary>{{ t('chat.diagnostics.observations') }} ({{ diagnostics.observations.length }})</summary>
      <p>{{ t('chat.diagnostics.scopeExamples') }}</p>
      <ul>
        <li v-for="{ kind, label, source } in diagnostics.observations" :key="source.id">
          {{ t(`chat.diagnostics.observation.${kind}`) }} · <code>{{ label }}</code>
          <div>{{ source.repository }} · {{ confidenceLabel(source.confidence) }}</div>
          <component :is="isSafeHttpUrl(source.url) ? 'a' : 'span'"
            v-bind="isSafeHttpUrl(source.url) ? { href: source.url, target: '_blank', rel: 'noopener noreferrer' } : {}"
            :title="source.commitSha">{{ source.filePath }} · {{ lineRange(source.startLine, source.endLine) }}
            · {{ shortSha(source.commitSha) }}</component>
        </li>
      </ul>
    </details>
  </div>
</template>

<style scoped>
.refusal-details { margin-bottom: 1rem; font-size: .9rem; overflow-wrap: anywhere; }
p { margin: 0 0 .5rem; }
ul { margin: .35rem 0 .75rem; padding-inline-start: 1.35rem; }
details { margin-top: .8rem; border-top: 1px solid var(--line); padding-top: .65rem; }
summary { cursor: pointer; font-weight: 600; }
details p, details li { margin-top: .65rem; }
details li div { color: var(--text-muted); }
</style>
