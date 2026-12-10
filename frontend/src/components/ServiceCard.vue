<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import DetectedProperties from '@/components/DetectedProperties.vue'
import IndexingProgressBar from '@/components/IndexingProgressBar.vue'
import StatusBadge from '@/components/StatusBadge.vue'
import type { CatalogService, IndexingJob } from '@/api/types'
import { useI18n } from '@/i18n'
import { formatDateTime, isFailureStatus, providerLabel, shortSha } from '@/lib/format'
import { projectionAvailabilityMessageKey } from '@/lib/projectionAvailability'

const props = defineProps<{
  service: CatalogService
  /** The run indexing this service right now, if any. */
  job: IndexingJob | null
  expanded: boolean
  /** This service is the one an action is running for. */
  busy: boolean
  /** Any catalog action is in flight, so every card pauses its buttons. */
  locked: boolean
}>()

const emit = defineEmits<{
  toggle: []
  edit: []
  activate: []
  reindex: []
  failure: []
}>()

const { t } = useI18n()
const hasIndexedCommit = computed(() => Boolean(props.service.lastIndexedCommit?.trim()))
const indexingActionTitle = computed(() => {
  if (!props.service.active) {
    return t(
      hasIndexedCommit.value
        ? 'services.activateBeforeReindex'
        : 'services.activateBeforeIndex',
    )
  }
  return t(
    hasIndexedCommit.value
      ? 'services.requestFullReindex'
      : 'services.requestFullIndex',
  )
})
const indexingActionLabel = computed(() =>
  t(hasIndexedCommit.value ? 'services.fullReindex' : 'services.fullIndex'),
)
const projectionMessage = computed(() => {
  const key = projectionAvailabilityMessageKey(props.service.architectureProjectionStatus)
  return key ? t(key) : ''
})

function summaryLine(): string {
  return [props.service.language, props.service.framework, props.service.buildTool]
    .filter((value): value is string => Boolean(value?.trim()))
    .join(' · ')
}

function monogram(): string {
  return props.service.name.slice(0, 2).toUpperCase()
}
</script>

<template>
  <article class="service-card" :class="{ 'service-card--open': expanded }">
    <div class="service-card__header">
      <h2 class="service-card__heading">
        <button
          class="service-card__toggle"
          type="button"
          :aria-expanded="expanded"
          :aria-controls="`service-body-${service.id}`"
          :title="expanded ? t('services.hideDetails') : t('services.showDetails')"
          @click="emit('toggle')"
        >
          <span class="service-card__chevron" aria-hidden="true"></span>
          <span class="service-monogram" aria-hidden="true">{{ monogram() }}</span>
          <span class="service-card__identity">
            <span class="service-card__titleline">
              <span class="service-card__name">{{ service.name }}</span>
              <span v-if="!service.active" class="inactive-pill">{{ t('services.inactive') }}</span>
            </span>
            <span class="service-card__repo">{{ service.repositoryUrl }}</span>
          </span>
          <span class="service-card__summary">
            <span v-if="summaryLine()">{{ summaryLine() }}</span>
            <code class="service-card__branch">{{ service.indexedBranch }}</code>
          </span>
        </button>
      </h2>
      <StatusBadge
        :status="service.lastIndexingStatus"
        :interactive="isFailureStatus(service.lastIndexingStatus)"
        :hint="t('failure.badgeHint')"
        @select="emit('failure')"
      />
      <span v-if="projectionMessage" class="mode-badge" role="status">
        {{ projectionMessage }}
      </span>
    </div>

    <!-- Outside the collapsible body on purpose: watching a run is exactly the case where an
         operator should not have to open every card to see whether anything is happening. -->
    <IndexingProgressBar :job="job" compact />

    <div v-show="expanded" :id="`service-body-${service.id}`" class="service-card__body">
      <DetectedProperties :source="service" />

      <dl class="service-facts">
        <div>
          <dt>{{ t('services.branch') }}</dt>
          <dd><code>{{ service.indexedBranch }}</code></dd>
        </div>
        <div>
          <dt>{{ t('services.sourceProject') }}</dt>
          <dd>{{ providerLabel(service.provider) }} · #{{ service.providerProjectId }}</dd>
        </div>
        <div>
          <dt>{{ t('services.group') }}</dt>
          <dd :title="service.groupPath ?? undefined">
            {{ service.groupPath ?? t('services.ungrouped') }}
          </dd>
        </div>
        <div>
          <dt>{{ t('services.lastCommit') }}</dt>
          <dd :title="service.lastIndexedCommit ?? undefined">
            <code>{{ shortSha(service.lastIndexedCommit) }}</code>
          </dd>
        </div>
        <div>
          <dt>{{ t('services.updatedAt') }}</dt>
          <dd>{{ formatDateTime(service.updatedAt) }}</dd>
        </div>
      </dl>

      <div class="service-card__footer">
        <RouterLink class="button button--secondary" :to="`/services/${service.id}`">
          {{ t('services.viewDetails') }}
        </RouterLink>
        <button class="button button--ghost" type="button" @click="emit('edit')">
          {{ t('services.edit') }}
        </button>
        <button
          class="button button--ghost"
          type="button"
          :disabled="locked"
          @click="emit('activate')"
        >
          {{ service.active ? t('services.deactivate') : t('services.activate') }}
        </button>
        <button
          class="button button--accent"
          type="button"
          :disabled="!service.active || locked"
          :title="indexingActionTitle"
          @click="emit('reindex')"
        >
          {{ busy ? t('services.working') : indexingActionLabel }}
        </button>
      </div>
    </div>
  </article>
</template>
