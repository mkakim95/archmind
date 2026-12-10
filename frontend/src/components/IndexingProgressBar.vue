<script setup lang="ts">
import { computed } from 'vue'
import type { IndexingJob } from '@/api/types'
import { useI18n } from '@/i18n'
import { formatDuration } from '@/lib/format'
import { describeIndexingProgress, isActiveJob } from '@/lib/indexingProgress'

const props = withDefaults(
  defineProps<{
    job: IndexingJob | null
    /** Compact leaves out the phase label, for the catalog card. */
    compact?: boolean
  }>(),
  { compact: false },
)

const { t } = useI18n()
const progress = computed(() => describeIndexingProgress(props.job))
/** A claimed run that has not counted its files yet: there is nothing to fill a bar with. */
const discovering = computed(() => !progress.value && isActiveJob(props.job))
const remaining = computed(() => {
  const millis = progress.value?.remainingMillis
  return millis == null ? '' : t('details.remaining', { duration: formatDuration(millis) })
})
</script>

<template>
  <div v-if="progress" class="indexing-progress" :class="{ 'indexing-progress--compact': compact }">
    <!--
      A run reports two passes: the repository-wide context read, then the analysis of each file.
      They move different counters, so the bar fills twice; the phase label is what keeps the
      second start from reading as a run that lost its progress.
    -->
    <div
      class="progress-track"
      :class="{ 'progress-track--context': progress.phase === 'CONTEXT' }"
      role="progressbar"
      :aria-label="t('details.progressAria')"
      :aria-valuenow="progress.percent"
      aria-valuemin="0"
      aria-valuemax="100"
      :aria-valuetext="`${progress.percent}%`"
    >
      <span :style="{ width: `${progress.percent}%` }"></span>
    </div>
    <p class="indexing-progress__copy">
      <span v-if="!compact && progress.steps > 1" class="indexing-progress__phase">
        {{ t('details.phase', { step: progress.step, steps: progress.steps }) }}
      </span>
      <!--
        The card carries the whole report; the service page prints its own file breakdown below
        the bar, so there the bar only has to explain the pass that breakdown cannot describe.
      -->
      <span v-if="progress.phase === 'CONTEXT'">
        {{
          compact
            ? t('services.contextProgress', { percent: progress.percent })
            : t('details.contextPass', {
                progress: progress.percent,
                read: progress.completed,
                total: progress.total,
              })
        }}
      </span>
      <span v-else-if="compact">
        {{
          t('services.fileProgress', {
            percent: progress.percent,
            completed: progress.completed,
            total: progress.total,
          })
        }}
      </span>
      <span v-if="remaining" class="indexing-progress__remaining">{{ remaining }}</span>
      <span v-if="job?.cancellationRequested" class="indexing-progress__stopping">
        {{ t('services.stopping') }}
      </span>
    </p>
  </div>

  <p
    v-else-if="discovering"
    class="indexing-progress__copy"
    :class="{ 'indexing-progress--compact': compact }"
  >
    <span>{{ t('services.discovering') }}</span>
    <span v-if="job?.cancellationRequested" class="indexing-progress__stopping">
      {{ t('services.stopping') }}
    </span>
  </p>
</template>
