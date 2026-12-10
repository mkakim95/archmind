import assert from 'node:assert/strict'
import test from 'node:test'
import { JSDOM } from 'jsdom'

const dom = new JSDOM('<!doctype html><html><body><main id="diagrams"></main></body></html>')
globalThis.window = dom.window
globalThis.document = dom.window.document
Object.defineProperty(globalThis, 'navigator', {
  configurable: true,
  value: dom.window.navigator,
})
globalThis.Element = dom.window.Element
globalThis.HTMLElement = dom.window.HTMLElement
globalThis.SVGElement = dom.window.SVGElement
globalThis.Node = dom.window.Node

Object.defineProperty(dom.window.SVGElement.prototype, 'getBBox', {
  configurable: true,
  value() {
    return { x: 0, y: 0, width: 120, height: 24 }
  },
})
Object.defineProperty(dom.window.SVGElement.prototype, 'getComputedTextLength', {
  configurable: true,
  value() {
    return 120
  },
})

const { default: mermaid } = await import('mermaid')
mermaid.initialize({
  startOnLoad: false,
  securityLevel: 'strict',
  theme: 'base',
  htmlLabels: false,
  flowchart: { htmlLabels: false },
})

const fixtures = [
  `flowchart LR
    n_20000000000000000000000000000003{{"resource.changed"}}:::archmindChannel
    n_20000000000000000000000000000005["archive-bucket"]:::archmindGeneric
    subgraph sg_10000000000000000000000000000001["source-service"]
        n_20000000000000000000000000000001[["source-service"]]:::archmindService
        n_20000000000000000000000000000002(["GET /api/resources/:id"]):::archmindEndpoint
        n_20000000000000000000000000000004[("public.resources")]:::archmindDatastore
    end
    subgraph sg_10000000000000000000000000000002["consumer-service"]
        n_20000000000000000000000000000006[["consumer-service"]]:::archmindService
        n_20000000000000000000000000000007(["POST /api/consumers"]):::archmindEndpoint
    end
    %% link-id: link:30000000-0000-0000-0000-000000000001 relations: relation:30000000-0000-0000-0000-000000000001
    n_20000000000000000000000000000001 l_30000000000000000000000000000001@-->|"EXPOSES API"| n_20000000000000000000000000000002
    %% link-id: link:30000000-0000-0000-0000-000000000003 relations: relation:30000000-0000-0000-0000-000000000003
    n_20000000000000000000000000000001 l_30000000000000000000000000000003@-->|"PRODUCES EVENT"| n_20000000000000000000000000000003
    %% link-id: link:30000000-0000-0000-0000-000000000004 relations: relation:30000000-0000-0000-0000-000000000004
    n_20000000000000000000000000000003 l_30000000000000000000000000000004@-->|"CONSUMES EVENT"| n_20000000000000000000000000000006
    %% link-id: link:30000000-0000-0000-0000-000000000005 relations: relation:30000000-0000-0000-0000-000000000005, relation:30000000-0000-0000-0000-000000000006
    n_20000000000000000000000000000001 l_30000000000000000000000000000005@-->|"READS TABLE, WRITES TABLE"| n_20000000000000000000000000000004
    %% link-id: link:30000000-0000-0000-0000-000000000007 relations: relation:30000000-0000-0000-0000-000000000007
    n_20000000000000000000000000000001 l_30000000000000000000000000000007@-->|"USES RESOURCE"| n_20000000000000000000000000000005
`,
  `flowchart LR
    n_40000000000000000000000000000001[["source-service &#34; &#93; &#60;safe&#62; &#124; &#96;"]]:::archmindService
    n_40000000000000000000000000000002[["consumer-service &#34; &#93; &#60;safe&#62; &#124; &#96;"]]:::archmindService
    %% link-id: link:40000000-0000-0000-0000-000000000001 relations: relation:40000000-0000-0000-0000-000000000001
    n_40000000000000000000000000000001 l_40000000000000000000000000000001@-->|"CALLS HTTP"| n_40000000000000000000000000000002
    %% link-id: link:40000000-0000-0000-0000-000000000002 relations: relation:40000000-0000-0000-0000-000000000002
    n_40000000000000000000000000000002 l_40000000000000000000000000000002@-->|"CALLS HTTP"| n_40000000000000000000000000000001
`,
]

function render(source, name) {
  return mermaid.render(name, source)
}

test('project Mermaid parses and renders every verified diagram fixture', async () => {
  for (const [index, fixture] of fixtures.entries()) {
    const parsed = await mermaid.parse(fixture)
    assert.match(parsed.diagramType, /^flowchart/)
    const { svg } = await render(fixture, `verified-diagram-${index}`)
    assert.match(svg, /^<svg/)
    assert.doesNotMatch(svg, /<script|javascript:/i)
  }
})

/**
 * The interface correlates a drawn node or edge back to its evidence through the identifiers
 * Mermaid writes into the SVG. Those identifiers are not part of Mermaid's documented API, so
 * this pins the shape the interaction layer depends on and fails loudly on an upgrade that
 * changes it.
 */
test('rendered SVG exposes the stable node and link identifiers', async () => {
  const { svg } = await render(fixtures[0], 'verified-diagram-identifiers')
  const document = new JSDOM(`<!doctype html><body>${svg}</body>`).window.document

  const mermaidIds = [...document.querySelectorAll('g.node')]
    .map((node) => /^flowchart-(.+)-\d+$/.exec(node.getAttribute('id'))?.[1])
    .toSorted()
  assert.deepEqual(mermaidIds, [
    'n_20000000000000000000000000000001',
    'n_20000000000000000000000000000002',
    'n_20000000000000000000000000000003',
    'n_20000000000000000000000000000004',
    'n_20000000000000000000000000000005',
    'n_20000000000000000000000000000006',
    'n_20000000000000000000000000000007',
  ])

  const linkIds = [...document.querySelectorAll('path.flowchart-link')]
    .map((link) => link.getAttribute('id'))
    .toSorted()
  assert.deepEqual(linkIds, [
    'l_30000000000000000000000000000001',
    'l_30000000000000000000000000000003',
    'l_30000000000000000000000000000004',
    'l_30000000000000000000000000000005',
    'l_30000000000000000000000000000007',
  ])
})

/** A boxed service must not swallow the identifiers of the nodes it encloses. */
test('rendered SVG keeps service boxes separate from the nodes inside them', async () => {
  const { svg } = await render(fixtures[0], 'verified-diagram-boxes')
  const document = new JSDOM(`<!doctype html><body>${svg}</body>`).window.document

  const clusters = [...document.querySelectorAll('g.cluster')].map((cluster) =>
    cluster.getAttribute('id'),
  )
  assert.deepEqual(clusters.toSorted(), [
    'sg_10000000000000000000000000000001',
    'sg_10000000000000000000000000000002',
  ])
  assert.equal(document.querySelectorAll('g.node').length, 7)
  assert.equal(document.querySelectorAll('g.cluster.node').length, 0)
})

/**
 * Shapes come from the serializer, colours from the stylesheet. Mermaid has to carry the class
 * name through to the node element for the theme-aware styling to reach it.
 */
test('rendered SVG carries the architecture kind as a style class', async () => {
  const { svg } = await render(fixtures[0], 'verified-diagram-classes')
  const document = new JSDOM(`<!doctype html><body>${svg}</body>`).window.document

  const classOf = (mermaidId) =>
    document.querySelector(`g.node[id^="flowchart-${mermaidId}-"]`)?.getAttribute('class') ?? ''

  assert.match(classOf('n_20000000000000000000000000000001'), /\barchmindService\b/)
  assert.match(classOf('n_20000000000000000000000000000002'), /\barchmindEndpoint\b/)
  assert.match(classOf('n_20000000000000000000000000000003'), /\barchmindChannel\b/)
  assert.match(classOf('n_20000000000000000000000000000004'), /\barchmindDatastore\b/)
  assert.match(classOf('n_20000000000000000000000000000005'), /\barchmindGeneric\b/)
})

/** Merging parallel relations is only worth it if the merged reading survives to the drawing. */
test('rendered SVG labels a merged link with every relation it draws', async () => {
  const { svg } = await render(fixtures[0], 'verified-diagram-merged-label')
  const document = new JSDOM(`<!doctype html><body>${svg}</body>`).window.document

  // Mermaid splits a long label across tspans, so the reading lives in the text, not the markup.
  const labels = [...document.querySelectorAll('g.edgeLabel')].map((label) =>
    label.textContent.replace(/\s+/g, ' ').trim(),
  )
  assert.ok(
    labels.includes('READS TABLE, WRITES TABLE'),
    `merged label missing from ${JSON.stringify(labels)}`,
  )
})
