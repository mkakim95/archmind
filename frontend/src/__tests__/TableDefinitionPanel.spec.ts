import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import TableDefinitionPanel from '@/components/TableDefinitionPanel.vue'
import type { DatabaseTableDefinition } from '@/lib/architecture'

describe('TableDefinitionPanel', () => {
  it('shows exact SQL types, constraints, and source DDL', () => {
    const definition: DatabaseTableDefinition = {
      source: 'SQL_DDL',
      columns: [
        {
          name: 'id',
          nameResolved: true,
          databaseType: 'UUID',
          columnDefinition: null,
          javaType: null,
          nullable: false,
          primaryKey: true,
          generated: true,
        },
      ],
      ddl: 'CREATE TABLE app.resource (id UUID PRIMARY KEY)',
      ddlOmitted: false,
      entity: null,
      evidenceId: null,
    }

    const wrapper = mount(TableDefinitionPanel, {
      props: { definition, tableName: 'app.resource' },
    })

    expect(wrapper.get('section').attributes('aria-label')).toBe('Table structure for app.resource')
    expect(wrapper.get('.table-definition__source').text()).toBe('SQL DDL')
    expect(wrapper.get('.table-definition__columns').text()).toContain('id')
    expect(wrapper.get('.table-definition__columns').text()).toContain('UUID')
    expect(wrapper.get('.table-definition__columns').text()).toContain('PK')
    expect(wrapper.get('.table-definition__columns').text()).toContain('GENERATED')
    expect(wrapper.get('.table-definition__columns').text()).toContain('NOT NULL')
    expect(wrapper.get('.table-definition__ddl pre').text()).toContain('CREATE TABLE app.resource')
  })

  it('labels Java types as entity evidence and does not render DDL', () => {
    const definition: DatabaseTableDefinition = {
      source: 'JPA_ENTITY',
      columns: [
        {
          name: 'createdAt',
          nameResolved: false,
          databaseType: null,
          columnDefinition: 'TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP',
          javaType: 'Instant',
          nullable: null,
          primaryKey: null,
          generated: null,
        },
      ],
      ddl: null,
      ddlOmitted: false,
      entity: 'com.acme.ResourceEntity',
      evidenceId: null,
    }

    const wrapper = mount(TableDefinitionPanel, {
      props: { definition, tableName: 'app.resource' },
    })

    expect(wrapper.text()).toContain('Java Entity')
    expect(wrapper.text()).toContain('com.acme.ResourceEntity')
    expect(wrapper.text()).toContain('Instant')
    expect(wrapper.text()).toContain('TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP')
    expect(wrapper.text()).toContain('JPA columnDefinition')
    expect(wrapper.text()).toContain('name not verified')
    expect(wrapper.text()).toContain('is not treated as an exact database type')
    expect(wrapper.find('.table-definition__ddl').exists()).toBe(false)
  })
})
