import { describe, expect, it } from 'vitest'

import { buildCatalogTree, groupOptions } from '@/lib/groups'
import { catalogService, serviceGroup } from './fixtures'

const platform = serviceGroup({ id: 'platform', name: 'Platform', path: 'platform' })
const billing = serviceGroup({
  id: 'billing',
  name: 'Billing',
  path: 'platform/billing',
  parentGroupId: 'platform',
})
const invoices = serviceGroup({
  id: 'invoices',
  name: 'Invoices',
  path: 'platform/billing/invoices',
  parentGroupId: 'billing',
})

describe('buildCatalogTree', () => {
  it('nests groups and counts the services of every subgroup', () => {
    const tree = buildCatalogTree(
      [billing, invoices, platform],
      [
        catalogService({ id: 'orders', name: 'Orders', groupId: 'billing' }),
        catalogService({ id: 'ledger', name: 'Ledger', groupId: 'invoices' }),
        catalogService({ id: 'legacy', name: 'Legacy', groupId: null }),
      ],
    )

    expect(tree.roots).toHaveLength(1)
    const root = tree.roots[0]!
    expect(root.group.name).toBe('Platform')
    expect(root.totalServices).toBe(2)
    expect(root.children.map((child) => child.group.name)).toEqual(['Billing'])
    expect(root.children[0]!.services.map((service) => service.name)).toEqual(['Orders'])
    expect(root.children[0]!.children[0]!.totalServices).toBe(1)
    expect(tree.ungrouped.map((service) => service.name)).toEqual(['Legacy'])
  })

  it('sorts groups and services by name', () => {
    const tree = buildCatalogTree(
      [serviceGroup({ id: 'zeta', name: 'Zeta', path: 'zeta' }), platform],
      [
        catalogService({ id: 'b', name: 'Beta', groupId: 'platform' }),
        catalogService({ id: 'a', name: 'Alpha', groupId: 'platform' }),
      ],
    )

    expect(tree.roots.map((node) => node.group.name)).toEqual(['Platform', 'Zeta'])
    expect(tree.roots[0]!.services.map((service) => service.name)).toEqual(['Alpha', 'Beta'])
  })

  it('keeps a service visible when its group is missing from the listing', () => {
    const tree = buildCatalogTree([], [catalogService({ groupId: 'removed' })])

    expect(tree.roots).toHaveLength(0)
    expect(tree.ungrouped).toHaveLength(1)
  })

  it('offers group paths with parents before their children', () => {
    expect(groupOptions([invoices, platform, billing]).map((group) => group.path)).toEqual([
      'platform',
      'platform/billing',
      'platform/billing/invoices',
    ])
  })
})
