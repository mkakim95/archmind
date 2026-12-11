<script setup lang="ts">
import { useId } from 'vue'
import type { Evidence } from '@/api/types'
import { useI18n } from '@/i18n'
import { confidenceLabel, isSafeHttpUrl, lineRange, shortSha } from '@/lib/format'

defineProps<{
  evidence: Evidence[]
  anchorPrefix?: string
}>()

const { t } = useI18n()
/** One page can list evidence more than once — for an answer and for a diagram selection. */
const headingId = useId()
</script>

<template>
  <section v-if="evidence.length" class="evidence-section" :aria-labelledby="headingId">
    <div class="section-heading section-heading--compact">
      <h3 :id="headingId">{{ t('evidence.title') }}</h3>
      <span class="count-pill">{{ evidence.length }}</span>
    </div>

    <ol class="evidence-list">
      <li v-for="(item, index) in evidence" :key="item.id"
          :id="anchorPrefix && anchorPrefix + '-' + item.id" :tabindex="anchorPrefix ? -1 : undefined" class="evidence-card">
        <div class="evidence-card__topline">
          <span class="repository-context"><template v-if="anchorPrefix"><span class="evidence-rank">[{{ index + 1 }}]</span> </template>{{ item.repository }}</span>
          <span class="evidence-confidence">
            <span class="evidence-confidence__bar" aria-hidden="true">
              <i :style="{ width: `${Math.min(100, Math.max(0, Math.round(item.confidence * 100)))}%` }"></i>
            </span>
            {{ confidenceLabel(item.confidence) }}
          </span>
        </div>
        <code class="evidence-path">{{ item.filePath }}</code>
        <div class="evidence-meta">
          <span>{{ lineRange(item.startLine, item.endLine) }}</span>
          <span :title="item.commitSha">
            {{ t('evidence.commit', { sha: shortSha(item.commitSha) }) }}
          </span>
          <span v-if="item.analyzer">{{ item.analyzer }}</span>
        </div>
        <a
          v-if="isSafeHttpUrl(item.url)"
          class="source-link"
          :href="item.url"
          target="_blank"
          rel="noopener noreferrer"
        >
          {{ t('evidence.openSource') }}
          <span aria-hidden="true">↗</span>
        </a>
        <span v-else class="source-link source-link--unavailable">
          {{ t('evidence.linkUnavailable') }}
        </span>
      </li>
    </ol>
  </section>
</template>
