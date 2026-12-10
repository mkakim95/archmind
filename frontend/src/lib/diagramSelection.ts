import type { DiagramEdge, DiagramLink, DiagramNode } from '@/api/types'
import { t, type MessageKey } from '@/i18n'

/**
 * What the reader picked out of a rendered diagram, and the evidence that backs it. The
 * identifiers are the stable ones from the payload, not the Mermaid ones, so a caller never
 * has to know how the diagram was drawn.
 */
export interface DiagramSelection {
  kind: 'node' | 'link'
  id: string
  label: string
  evidenceIds: string[]
}

const NODE_PREFIX = 'node:'
const LINK_PREFIX = 'link:'

/**
 * Mermaid identifiers for a stable node or edge id, mirroring the serializer that produced the
 * diagram source (`StableDiagramIds` on the backend). Both sides drop the dashes, which is what
 * keeps Mermaid's own `flowchart-<id>-<index>` node identifier unambiguous to split apart again.
 *
 * A diagram whose identifiers were not minted by that serializer simply yields no match, and it
 * stays a picture rather than becoming interactive.
 */
export function mermaidNodeId(stableNodeId: string): string | null {
  if (!stableNodeId.startsWith(NODE_PREFIX)) return null
  return `n_${stableNodeId.slice(NODE_PREFIX.length).replaceAll('-', '')}`
}

export function mermaidLinkId(stableLinkId: string): string | null {
  if (!stableLinkId.startsWith(LINK_PREFIX)) return null
  return `l_${stableLinkId.slice(LINK_PREFIX.length).replaceAll('-', '')}`
}

/** The Mermaid node id inside the `flowchart-<id>-<index>` identifier of a rendered node. */
export function renderedNodeId(domId: string | null): string | null {
  if (!domId) return null
  const match = /^flowchart-(.+)-\d+$/.exec(domId)
  return match?.[1] ?? null
}

/**
 * Relation types this build has copy for. The vocabulary is open — an analyzer added later can
 * report a relation nobody has translated yet — so {@link relationLabel} reads an unknown type
 * out as it arrived instead of hiding the relation or naming it wrongly.
 */
export const RELATION_MESSAGE_KEYS: Record<string, MessageKey> = {
  CALLS_HTTP: 'relation.CALLS_HTTP',
  EXPOSES_API: 'relation.EXPOSES_API',
  PRODUCES_EVENT: 'relation.PRODUCES_EVENT',
  CONSUMES_EVENT: 'relation.CONSUMES_EVENT',
  READS_TABLE: 'relation.READS_TABLE',
  WRITES_TABLE: 'relation.WRITES_TABLE',
  REFERENCES_TABLE: 'relation.REFERENCES_TABLE',
}

export function relationLabel(type: string): string {
  const key = RELATION_MESSAGE_KEYS[type]
  return key ? t(key) : type.replaceAll('_', ' ')
}

/**
 * Reading name for a link, used as its accessible name and in the evidence heading. A merged
 * link names every relation it draws, so the reader sees that one arrow carries several facts.
 */
export function linkLabel(link: DiagramLink, nodes: DiagramNode[]): string {
  const name = (id: string) => nodes.find((node) => node.id === id)?.label ?? id
  const relations = link.relationTypes.map(relationLabel).join(', ')
  return `${name(link.sourceNodeId)} → ${relations} → ${name(link.targetNodeId)}`
}

/** The evidence behind every relation a link draws, in payload order and without repeats. */
export function linkEvidenceIds(link: DiagramLink, edges: DiagramEdge[]): string[] {
  const drawn = new Set(link.edgeIds)
  return [
    ...new Set(edges.filter((edge) => drawn.has(edge.id)).flatMap((edge) => edge.evidenceIds)),
  ]
}

/**
 * Everything that stays lit when one element is selected: the selection itself, the links that
 * touch a selected node, and the nodes at both ends of a selected link. Anything absent is
 * dimmed, so a reader can follow a single connection through a dense graph.
 */
export function relatedIds(
  selection: DiagramSelection | null,
  links: DiagramLink[],
): { nodes: Set<string>; links: Set<string> } {
  const related = { nodes: new Set<string>(), links: new Set<string>() }
  if (!selection) return related

  if (selection.kind === 'node') {
    related.nodes.add(selection.id)
    for (const link of links) {
      if (link.sourceNodeId !== selection.id && link.targetNodeId !== selection.id) continue
      related.links.add(link.id)
      related.nodes.add(link.sourceNodeId)
      related.nodes.add(link.targetNodeId)
    }
    return related
  }

  const selected = links.find((link) => link.id === selection.id)
  if (!selected) return related
  related.links.add(selected.id)
  related.nodes.add(selected.sourceNodeId)
  related.nodes.add(selected.targetNodeId)
  return related
}
