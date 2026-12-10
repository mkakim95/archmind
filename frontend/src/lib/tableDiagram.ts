import type { DatabaseTable } from '@/lib/architecture'

/**
 * Mermaid source for the foreign keys between tables. Only tables that take
 * part in a key are drawn — isolated boxes would carry no information.
 */
export function foreignKeyDiagram(tables: DatabaseTable[]): string {
  const related = tables.filter(
    (table) => table.references.length > 0 || table.referencedBy.length > 0,
  )
  if (!related.some((table) => table.references.length > 0)) return ''

  const nodeIds = new Map<string, string>()
  related.forEach((table, index) => nodeIds.set(table.id, `fk_${index}`))

  const lines = ['flowchart LR']
  for (const table of related) {
    lines.push(`    ${nodeIds.get(table.id)}["${escapeLabel(table.qualifiedName)}"]`)
  }
  for (const table of related) {
    for (const reference of table.references) {
      const target = nodeIds.get(reference.tableId)
      if (!target) continue
      lines.push(`    ${nodeIds.get(table.id)} --> ${target}`)
    }
  }
  return `${lines.join('\n')}\n`
}

function escapeLabel(value: string): string {
  return value.replace(/[^A-Za-z0-9_. -]/g, '').slice(0, 120)
}
