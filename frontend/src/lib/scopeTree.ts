import type { CatalogService } from '@/api/types'
import type { CatalogTree, GroupNode } from './groups'

type Row =
  | { kind: 'group'; id: string; name: string; depth: number; ids: string[] }
  | { kind: 'service'; id: string; depth: number; service: CatalogService }

/** Keep matching services and their ancestors visible. Group membership is independent of the filter. */
export function scopeRows(tree: CatalogTree, search: string, collapsed: Set<string>): Row[] {
  const query = search.trim().toLocaleLowerCase()
  const matches = (s: CatalogService) => s.name.toLocaleLowerCase().includes(query)
  const services = (items: CatalogService[], depth: number): Row[] => items.filter(matches)
    .map(service => ({ kind: 'service', id: service.id, depth, service }))

  function visit(node: GroupNode, depth: number): { ids: string[]; rows: Row[] } {
    const children = node.children.map(child => visit(child, depth + 1))
    const ids = [...node.services.map(s => s.id), ...children.flatMap(c => c.ids)]
    const body = [...children.flatMap(c => c.rows), ...services(node.services, depth + 1)]
    if (!body.length) return { ids, rows: [] }
    const row: Row = { kind: 'group', id: node.group.id, name: node.group.name, depth, ids }
    return { ids, rows: !query && collapsed.has(row.id) ? [row] : [row, ...body] }
  }
  return [...tree.roots.flatMap(n => visit(n, 0).rows), ...services(tree.ungrouped, 0)]
}
