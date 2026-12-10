<script setup lang="ts">
import type { Evidence } from '@/api/types'
import FactEvidence from '@/components/FactEvidence.vue'
import { useI18n, type MessageKey } from '@/i18n'
import type {
  DatabaseColumnDefinition,
  DatabaseTableDefinition,
  TableDefinitionSource,
} from '@/lib/architecture'

defineProps<{
  tableName: string
  definition: DatabaseTableDefinition
  evidence?: Evidence[]
}>()

const { t } = useI18n()

const SOURCE_LABEL_KEYS: Record<TableDefinitionSource, MessageKey> = {
  SQL_DDL: 'architecture.tableSourceSql',
  JPA_ENTITY: 'architecture.tableSourceJpa',
}

const SOURCE_HINT_KEYS: Record<TableDefinitionSource, MessageKey> = {
  SQL_DDL: 'architecture.tableSourceSqlHint',
  JPA_ENTITY: 'architecture.tableSourceJpaHint',
}

function hasConstraint(column: DatabaseColumnDefinition): boolean {
  return column.primaryKey === true || column.generated === true || column.nullable !== null
}
</script>

<template>
  <section
    class="table-definition"
    :aria-label="t('architecture.tableStructureFor', { table: tableName })"
  >
    <div class="table-definition__heading">
      <h3>
        {{ t('architecture.tableStructure') }}
        <span class="sr-only">— {{ tableName }}</span>
      </h3>
      <span class="table-definition__source">{{ t(SOURCE_LABEL_KEYS[definition.source]) }}</span>
      <span class="table-definition__count">
        {{ t('architecture.tableColumns', { count: definition.columns.length }) }}
      </span>
      <span v-if="definition.entity" class="table-definition__entity">
        {{ t('architecture.tableEntity') }}
        <code>{{ definition.entity }}</code>
      </span>
    </div>

    <p class="table-definition__hint">{{ t(SOURCE_HINT_KEYS[definition.source]) }}</p>

    <div v-if="definition.columns.length" class="table-definition__scroll">
      <table class="table-definition__columns">
        <thead>
          <tr>
            <th scope="col">{{ t('architecture.tableColumn') }}</th>
            <th scope="col">{{ t('architecture.tableType') }}</th>
            <th scope="col">{{ t('architecture.tableConstraints') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(column, index) in definition.columns" :key="`${column.name}:${index}`">
            <td>
              <code>{{ column.name }}</code>
              <span
                v-if="column.nameResolved === false"
                class="table-definition__qualifier"
                :title="t('architecture.tableNameUnresolvedHint')"
              >
                {{ t('architecture.tableNameUnresolved') }}
              </span>
            </td>
            <td>
              <span v-if="column.databaseType" class="table-definition__type-value">
                <code>{{ column.databaseType }}</code>
              </span>
              <span v-if="column.columnDefinition" class="table-definition__type-value">
                <code>{{ column.columnDefinition }}</code>
                <span class="table-definition__qualifier">
                  {{ t('architecture.tableJpaColumnDefinition') }}
                </span>
              </span>
              <span v-if="column.javaType" class="table-definition__type-value">
                <code>{{ column.javaType }}</code>
                <span class="table-definition__qualifier">
                  {{ t('architecture.tableJavaType') }}
                </span>
              </span>
              <span
                v-if="!column.databaseType && !column.columnDefinition && !column.javaType"
                class="table-definition__unknown"
              >
                {{ t('architecture.tableTypeUnknown') }}
              </span>
            </td>
            <td>
              <span v-if="column.primaryKey === true" class="table-definition__constraint">
                {{ t('architecture.tablePrimaryKey') }}
              </span>
              <span v-if="column.generated === true" class="table-definition__constraint">
                {{ t('architecture.tableGenerated') }}
              </span>
              <span v-if="column.nullable === false" class="table-definition__constraint">
                {{ t('architecture.tableNotNull') }}
              </span>
              <span v-else-if="column.nullable === true" class="table-definition__constraint">
                {{ t('architecture.tableNullable') }}
              </span>
              <span v-if="!hasConstraint(column)" class="table-definition__unknown">—</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-else class="table-definition__empty">{{ t('architecture.tableColumnsUnavailable') }}</p>

    <details v-if="definition.source === 'SQL_DDL' && definition.ddl" class="table-definition__ddl">
      <summary>{{ t('architecture.tableExactDdl') }}</summary>
      <pre><code>{{ definition.ddl }}</code></pre>
    </details>
    <p v-else-if="definition.source === 'SQL_DDL' && definition.ddlOmitted" class="table-definition__empty">
      {{ t('architecture.tableDdlOmitted') }}
    </p>

    <FactEvidence v-if="evidence?.length" :evidence="evidence" />
  </section>
</template>
