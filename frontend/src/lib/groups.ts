import type { CatalogService, ServiceGroup } from '@/api/types'

export interface GroupNode {
  group: ServiceGroup
  children: GroupNode[]
  services: CatalogService[]
  /** Services in this group and in every subgroup below it. */
  totalServices: number
}

export interface CatalogTree {
  roots: GroupNode[]
  ungrouped: CatalogService[]
}

/**
 * Arranges the flat catalog into the group tree the listing renders. Services
 * whose group is unknown to the client stay in {@link CatalogTree.ungrouped}, so
 * a stale group list never hides a service.
 */
export function buildCatalogTree(
  groups: ServiceGroup[],
  services: CatalogService[],
): CatalogTree {
  const nodes = new Map<string, GroupNode>(
    groups.map((group) => [group.id, { group, children: [], services: [], totalServices: 0 }]),
  )
  const roots: GroupNode[] = []
  const ungrouped: CatalogService[] = []

  for (const group of groups) {
    const node = nodes.get(group.id)
    if (!node) continue
    const parent = group.parentGroupId ? nodes.get(group.parentGroupId) : undefined
    if (parent) parent.children.push(node)
    else roots.push(node)
  }

  for (const service of services) {
    const node = service.groupId ? nodes.get(service.groupId) : undefined
    if (node) node.services.push(service)
    else ungrouped.push(service)
  }

  for (const node of nodes.values()) {
    node.children.sort(byGroupName)
    node.services.sort(byName)
  }
  roots.sort(byGroupName)
  roots.forEach(countServices)

  return { roots, ungrouped }
}

/** Group paths as the service form offers them, parents before their children. */
export function groupOptions(groups: ServiceGroup[]): ServiceGroup[] {
  return [...groups].sort((left, right) => left.path.localeCompare(right.path))
}

function countServices(node: GroupNode): number {
  node.totalServices =
    node.services.length + node.children.reduce((total, child) => total + countServices(child), 0)
  return node.totalServices
}

function byGroupName(left: GroupNode, right: GroupNode): number {
  return byName(left.group, right.group)
}

function byName(left: { name: string }, right: { name: string }): number {
  return left.name.localeCompare(right.name)
}
