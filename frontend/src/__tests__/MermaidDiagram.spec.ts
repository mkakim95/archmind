import { flushPromises, mount } from '@vue/test-utils'
import mermaid from 'mermaid'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { VerifiedDiagram } from '@/api/types'
import MermaidDiagram from '@/components/MermaidDiagram.vue'
import { setLocale } from '@/i18n'
import { emptyDiagram, sourceEvidence } from './fixtures'

vi.mock('mermaid', () => ({
  default: { initialize: vi.fn(), parse: vi.fn(), render: vi.fn() },
}))

const SERVICE = 'node:20000000-0000-0000-0000-000000000001'
const TABLE = 'node:20000000-0000-0000-0000-000000000002'
const READS = 'relation:30000000-0000-0000-0000-000000000001'
const WRITES = 'relation:30000000-0000-0000-0000-000000000002'
const TABLE_LINK = 'link:30000000-0000-0000-0000-000000000001'

/**
 * The structure Mermaid actually produces for this project's diagram source. The real thing is
 * checked against Mermaid itself in `tests/verified-diagrams.test.mjs`; standing in for it here
 * keeps the interaction test fast and free of layout measurement.
 */
const RENDERED_SVG = `<svg xmlns="http://www.w3.org/2000/svg" id="archmind" viewBox="0 0 400 200">
  <g class="root">
    <g class="clusters">
      <g class="cluster" id="sg_10000000000000000000000000000001"><rect width="200" height="80"></rect></g>
    </g>
    <g class="edgePaths">
      <path class="edge-thickness-normal flowchart-link" id="l_30000000000000000000000000000001" d="M10,10L120,10"></path>
    </g>
    <g class="nodes">
      <g class="node default archmindService" id="flowchart-n_20000000000000000000000000000001-0"><rect width="80" height="30"></rect></g>
      <g class="node default archmindDatastore" id="flowchart-n_20000000000000000000000000000002-1"><path d="M0,0L10,10"></path></g>
    </g>
  </g>
</svg>`

function architectureDiagram(): VerifiedDiagram {
  return emptyDiagram({
    mermaid: 'flowchart LR\n    n_1[["source-service"]]:::archmindService\n',
    nodes: [
      {
        id: SERVICE,
        serviceId: 'source-service',
        type: 'SERVICE',
        label: 'source-service',
        evidenceIds: ['evidence-1'],
      },
      {
        id: TABLE,
        serviceId: null,
        type: 'DATA_RESOURCE',
        label: 'public.resources',
        evidenceIds: ['evidence-2'],
      },
    ],
    edges: [
      {
        id: READS,
        serviceId: 'source-service',
        sourceNodeId: SERVICE,
        targetNodeId: TABLE,
        type: 'READS_TABLE',
        evidenceIds: ['evidence-2'],
      },
      {
        id: WRITES,
        serviceId: 'source-service',
        sourceNodeId: SERVICE,
        targetNodeId: TABLE,
        type: 'WRITES_TABLE',
        evidenceIds: ['evidence-3'],
      },
    ],
    links: [
      {
        id: TABLE_LINK,
        sourceNodeId: SERVICE,
        targetNodeId: TABLE,
        edgeIds: [READS, WRITES],
        relationTypes: ['READS_TABLE', 'WRITES_TABLE'],
      },
    ],
    evidence: [
      sourceEvidence({ id: 'evidence-1', filePath: 'src/main/java/SourceService.java' }),
      sourceEvidence({ id: 'evidence-2', filePath: 'src/main/resources/schema.sql' }),
      sourceEvidence({ id: 'evidence-3', filePath: 'src/main/java/SourceRepository.java' }),
    ],
  })
}

async function mountDiagram() {
  const wrapper = mount(MermaidDiagram, { props: { diagram: architectureDiagram() } })
  await flushPromises()
  return wrapper
}

const nodeElement = (wrapper: Awaited<ReturnType<typeof mountDiagram>>, mermaidId: string) =>
  wrapper.element.querySelector(`g.node[id^="flowchart-${mermaidId}-"]`)

describe('MermaidDiagram', () => {
  beforeEach(() => {
    setLocale('en', false)
    vi.mocked(mermaid.parse).mockResolvedValue({ diagramType: 'flowchart-v2', config: {} })
    vi.mocked(mermaid.render).mockResolvedValue({ svg: RENDERED_SVG, diagramType: 'flowchart-v2' })
  })

  it('shows no evidence until something in the diagram is selected', async () => {
    const wrapper = await mountDiagram()

    expect(wrapper.text()).toContain('Select a node or a link to see the code behind it.')
    expect(wrapper.text()).not.toContain('SourceService.java')
  })

  it('shows the evidence behind a node when the node is picked', async () => {
    const wrapper = await mountDiagram()

    nodeElement(wrapper, 'n_20000000000000000000000000000001')?.dispatchEvent(
      new MouseEvent('click', { bubbles: true }),
    )
    await flushPromises()

    expect(wrapper.text()).toContain('Evidence for source-service')
    expect(wrapper.text()).toContain('src/main/java/SourceService.java')
    expect(wrapper.text()).not.toContain('schema.sql')
  })

  /**
   * The two relations to the table share one arrow, so picking it has to name both and show
   * the evidence behind both.
   */
  it('names every relation a merged link draws and shows all of their evidence', async () => {
    const wrapper = await mountDiagram()

    wrapper.element
      .querySelector('.archmind-edge-hit')
      ?.dispatchEvent(new MouseEvent('click', { bubbles: true }))
    await flushPromises()

    expect(wrapper.text()).toContain(
      'Evidence for source-service → reads table, writes table → public.resources',
    )
    expect(wrapper.text()).toContain('src/main/resources/schema.sql')
    expect(wrapper.text()).toContain('src/main/java/SourceRepository.java')
  })

  it('draws one arrow for the two relations between the same pair', async () => {
    const wrapper = await mountDiagram()

    expect(wrapper.element.querySelectorAll('.archmind-edge-hit')).toHaveLength(1)
  })

  it('dims what the selection does not touch and lights what it does', async () => {
    const wrapper = await mountDiagram()

    nodeElement(wrapper, 'n_20000000000000000000000000000001')?.dispatchEvent(
      new MouseEvent('click', { bubbles: true }),
    )
    await flushPromises()

    const service = nodeElement(wrapper, 'n_20000000000000000000000000000001')
    const table = nodeElement(wrapper, 'n_20000000000000000000000000000002')
    expect(service?.classList.contains('is-selected')).toBe(true)
    expect(service?.getAttribute('aria-pressed')).toBe('true')
    // The table sits at the far end of the only edge, so it stays lit alongside the selection.
    expect(table?.classList.contains('is-dimmed')).toBe(false)
  })

  it('clears the selection when the same element is picked again', async () => {
    const wrapper = await mountDiagram()
    const click = () =>
      nodeElement(wrapper, 'n_20000000000000000000000000000001')?.dispatchEvent(
        new MouseEvent('click', { bubbles: true }),
      )

    click()
    await flushPromises()
    click()
    await flushPromises()

    expect(wrapper.text()).not.toContain('Evidence for source-service')
    expect(
      nodeElement(wrapper, 'n_20000000000000000000000000000001')?.getAttribute('aria-pressed'),
    ).toBe('false')
  })

  it('reaches the diagram by keyboard', async () => {
    const wrapper = await mountDiagram()
    const service = nodeElement(wrapper, 'n_20000000000000000000000000000001')

    expect(service?.getAttribute('role')).toBe('button')
    expect(service?.getAttribute('tabindex')).toBe('0')
    expect(service?.getAttribute('aria-label')).toBe(
      'Node “source-service”. Show the code behind it',
    )

    service?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()

    expect(wrapper.text()).toContain('Evidence for source-service')
  })

  /**
   * A diagram whose identifiers were not minted by the verified serializer must stay a picture
   * rather than wiring shapes to facts that were never matched to them.
   */
  it('leaves the diagram inert when its identifiers are not the verified ones', async () => {
    const wrapper = mount(MermaidDiagram, {
      props: {
        diagram: emptyDiagram({
          nodes: [
            {
              id: 'orders-node',
              serviceId: 'orders',
              type: 'SERVICE',
              label: 'orders',
              evidenceIds: ['evidence-1'],
            },
          ],
          evidence: [sourceEvidence({ id: 'evidence-1' })],
        }),
      },
    })
    await flushPromises()

    expect(wrapper.element.querySelector('.archmind-selectable')).toBeNull()
  })
})
