<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import ArchitecturePage from '@/components/ArchitecturePage.vue'
import ImpactAction from '@/components/ImpactAction.vue'
import FactEvidence from '@/components/FactEvidence.vue'
import MermaidCanvas from '@/components/MermaidCanvas.vue'
import TableDefinitionPanel from '@/components/TableDefinitionPanel.vue'
import { useServiceArchitecture } from '@/composables/useServiceArchitecture'
import { useI18n } from '@/i18n'
import { evidenceFor, TABLE_ACCESS_MESSAGE_KEYS, type TableAccess } from '@/lib/architecture'
import { foreignKeyDiagram } from '@/lib/tableDiagram'

const { t } = useI18n()
const route = useRoute()
const serviceId = computed(() => String(route.params.id ?? ''))
const { service, diagram, inventory, loading, error, notice } = useServiceArchitecture(serviceId)
const tables = computed(() => inventory.value.tables)
const relationsDiagram = computed(() => foreignKeyDiagram(tables.value))

function accessLabel(access: TableAccess): string {
  return t(TABLE_ACCESS_MESSAGE_KEYS[access])
}
</script>

<template>
  <ArchitecturePage
    :service-id="serviceId"
    :service-name="service?.name ?? ''"
    icon="DB"
    :title="t('details.databaseTitle')"
    :description="t('details.databaseDescription')"
    :count="tables.length"
    :loading="loading"
    :error="error"
    :notice="notice"
    :empty="!tables.length"
  >
    <section v-if="relationsDiagram" class="diagram-panel" aria-labelledby="table-relations-title">
      <div class="section-heading section-heading--compact">
        <h2 id="table-relations-title">{{ t('architecture.foreignKeys') }}</h2>
      </div>
      <p class="architecture-page__hint">{{ t('architecture.foreignKeysHint') }}</p>
      <MermaidCanvas :source="relationsDiagram" :ariaLabel="t('architecture.foreignKeys')" />
    </section>

    <ul class="fact-list">
      <li v-for="table in tables" :key="table.id" class="fact-card">
        <div class="fact-card__headline">
          <span class="access-badge" :class="`access-badge--${table.access.toLowerCase()}`">
            {{ accessLabel(table.access) }}
          </span>
          <code class="fact-card__title">{{ table.qualifiedName }}</code>
          <span v-if="table.queries.length" class="count-pill">
            {{ t('architecture.queries', { count: table.queries.length }) }}
          </span>
          <ImpactAction :service-id="serviceId" :fact-ids="[table.id]" />
        </div>

        <TableDefinitionPanel
          v-if="table.definition"
          :table-name="table.qualifiedName"
          :definition="table.definition"
          :evidence="evidenceFor(
            diagram,
            table.definition.evidenceId ? [table.definition.evidenceId] : [],
          )"
        />
        <section
          v-else
          class="table-definition"
          :aria-label="t('architecture.tableStructureFor', { table: table.qualifiedName })"
        >
          <div class="table-definition__heading">
            <h3>
              {{ t('architecture.tableStructure') }}
              <span class="sr-only">— {{ table.qualifiedName }}</span>
            </h3>
          </div>
          <p class="table-definition__empty">
            {{ t('architecture.tableDefinitionUnavailable') }}
          </p>
        </section>

        <dl class="fact-card__details">
          <template v-if="table.references.length">
            <dt>{{ t('architecture.referencesTables') }}</dt>
            <dd>
              <code v-for="reference in table.references" :key="reference.id">
                {{ reference.qualifiedName }}
              </code>
            </dd>
          </template>
          <template v-if="table.referencedBy.length">
            <dt>{{ t('architecture.referencedByTables') }}</dt>
            <dd>
              <code v-for="reference in table.referencedBy" :key="reference.id">
                {{ reference.qualifiedName }}
              </code>
            </dd>
          </template>
          <template v-if="table.queries.length">
            <dt>{{ t('architecture.statements') }}</dt>
            <dd>
              <span v-for="query in table.queries" :key="query.id" class="table-query">
                <span class="access-badge access-badge--inline" :class="`access-badge--${query.access.toLowerCase()}`">
                  {{ accessLabel(query.access) }}
                </span>
                <code>{{ query.symbol }}</code>
              </span>
            </dd>
          </template>
        </dl>

        <FactEvidence :evidence="evidenceFor(diagram, table.evidenceIds)" />
      </li>
    </ul>
  </ArchitecturePage>
</template>
