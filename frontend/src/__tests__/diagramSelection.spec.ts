import { describe, expect, it } from 'vitest'

import type { DiagramEdge, DiagramLink, DiagramNode } from '@/api/types'
import { setLocale } from '@/i18n'
import {
  linkEvidenceIds,
  linkLabel,
  mermaidLinkId,
  mermaidNodeId,
  relatedIds,
  relationLabel,
  renderedNodeId,
  type DiagramSelection,
} from '@/lib/diagramSelection'

const SOURCE = 'node:20000000-0000-0000-0000-000000000001'
const TARGET = 'node:20000000-0000-0000-0000-000000000002'
const AWAY = 'node:20000000-0000-0000-0000-000000000003'

function node(id: string, label: string): DiagramNode {
  return { id, serviceId: null, type: 'SERVICE', label, evidenceIds: [] }
}

function edge(id: string, type: string, evidenceIds: string[]): DiagramEdge {
  return {
    id,
    serviceId: 'source-service',
    sourceNodeId: SOURCE,
    targetNodeId: TARGET,
    type,
    evidenceIds,
  }
}

function link(
  id: string,
  sourceNodeId: string,
  targetNodeId: string,
  relationTypes: string[],
  edgeIds: string[] = [],
): DiagramLink {
  return { id, sourceNodeId, targetNodeId, edgeIds, relationTypes }
}

describe('mermaid identifiers', () => {
  it('mirrors the identifiers the serializer wrote into the diagram source', () => {
    expect(mermaidNodeId(SOURCE)).toBe('n_20000000000000000000000000000001')
    expect(mermaidLinkId('link:30000000-0000-0000-0000-000000000009')).toBe(
      'l_30000000000000000000000000000009',
    )
  })

  it('reads a Mermaid node identifier back out of the rendered element id', () => {
    expect(renderedNodeId('flowchart-n_20000000000000000000000000000001-0')).toBe(
      'n_20000000000000000000000000000001',
    )
    expect(renderedNodeId('flowchart-n_20000000000000000000000000000001-17')).toBe(
      'n_20000000000000000000000000000001',
    )
  })

  /**
   * A diagram assembled anywhere other than the verified serializer must not be wired up to
   * shapes that were never matched to it.
   */
  it('refuses identifiers that did not come from the verified serializer', () => {
    expect(mermaidNodeId('orders-node')).toBeNull()
    expect(mermaidLinkId('relation:30000000-0000-0000-0000-000000000009')).toBeNull()
    expect(mermaidLinkId('http-edge')).toBeNull()
    expect(renderedNodeId('some-other-element')).toBeNull()
    expect(renderedNodeId(null)).toBeNull()
  })
})

describe('relation labels', () => {
  it('reads a known relation out in the active language', () => {
    setLocale('en', false)
    expect(relationLabel('READS_TABLE')).toBe('reads table')
    setLocale('ru', false)
    expect(relationLabel('READS_TABLE')).toBe('читает таблицу')
  })

  /** The relation vocabulary is open: a later analyzer can report one nobody has translated. */
  it('reads an untranslated relation out as it arrived', () => {
    setLocale('en', false)
    expect(relationLabel('MOUNTS_OBJECT_STORAGE')).toBe('MOUNTS OBJECT STORAGE')
  })

  it('names a link by both of its ends', () => {
    setLocale('en', false)
    const nodes = [node(SOURCE, 'source-service'), node(TARGET, 'public.resources')]

    expect(linkLabel(link('link:1', SOURCE, TARGET, ['READS_TABLE']), nodes)).toBe(
      'source-service → reads table → public.resources',
    )
  })

  /** One arrow can carry several facts, and its name has to say so. */
  it('names every relation a merged link draws', () => {
    setLocale('en', false)
    const nodes = [node(SOURCE, 'source-service'), node(TARGET, 'public.resources')]

    expect(
      linkLabel(link('link:1', SOURCE, TARGET, ['READS_TABLE', 'WRITES_TABLE']), nodes),
    ).toBe('source-service → reads table, writes table → public.resources')
  })
})

describe('the evidence behind a merged link', () => {
  const edges = [
    edge('relation:1', 'READS_TABLE', ['evidence-1', 'evidence-2']),
    edge('relation:2', 'WRITES_TABLE', ['evidence-2', 'evidence-3']),
    edge('relation:3', 'REFERENCES_TABLE', ['evidence-9']),
  ]

  it('collects every relation it draws, without repeating shared evidence', () => {
    const merged = link('link:1', SOURCE, TARGET, ['READS_TABLE', 'WRITES_TABLE'], [
      'relation:1',
      'relation:2',
    ])

    expect(linkEvidenceIds(merged, edges)).toEqual(['evidence-1', 'evidence-2', 'evidence-3'])
  })

  it('ignores edges the link does not draw', () => {
    const single = link('link:1', SOURCE, TARGET, ['READS_TABLE'], ['relation:1'])

    expect(linkEvidenceIds(single, edges)).toEqual(['evidence-1', 'evidence-2'])
  })
})

describe('what a selection keeps lit', () => {
  const links = [
    link('link:1', SOURCE, TARGET, ['READS_TABLE', 'WRITES_TABLE']),
    link('link:2', AWAY, AWAY, ['CALLS_HTTP']),
  ]

  function selection(kind: 'node' | 'link', id: string): DiagramSelection {
    return { kind, id, label: id, evidenceIds: [] }
  }

  it('keeps a selected node with every link that touches it and both of their ends', () => {
    const related = relatedIds(selection('node', SOURCE), links)

    expect([...related.links]).toEqual(['link:1'])
    expect([...related.nodes].sort()).toEqual([SOURCE, TARGET])
  })

  it('keeps a selected link with the nodes at both of its ends', () => {
    const related = relatedIds(selection('link', 'link:1'), links)

    expect([...related.links]).toEqual(['link:1'])
    expect([...related.nodes].sort()).toEqual([SOURCE, TARGET])
  })

  it('keeps everything lit when nothing is selected', () => {
    const related = relatedIds(null, links)

    expect(related.nodes.size).toBe(0)
    expect(related.links.size).toBe(0)
  })

  it('lights nothing for a selection the diagram no longer contains', () => {
    const related = relatedIds(selection('link', 'link:removed'), links)

    expect(related.links.size).toBe(0)
    expect(related.nodes.size).toBe(0)
  })
})
