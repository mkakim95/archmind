// Scratch probe: what a real browser actually shows for each label encoding. Not part of the app.
import mermaid from 'mermaid'

mermaid.initialize({
  startOnLoad: false,
  securityLevel: 'strict',
  theme: 'base',
  htmlLabels: false,
  flowchart: { htmlLabels: false },
})

const TARGET = 'a"b]c<d>e|f`g#h'
const AMPERSAND = 'a&#34;b&#93;c&#60;d&#62;e&#124;f&#96;g&#35;h'
const BARE = 'a#34;b#93;c#60;d#62;e#124;f#96;g#35;h'

const cases: [string, string][] = [
  ['node / ampersand+numeric', `flowchart LR\n    n_a["${AMPERSAND}"]\n`],
  ['node / bare numeric', `flowchart LR\n    n_a["${BARE}"]\n`],
  ['cluster / ampersand+numeric', `flowchart LR\n    subgraph sg_1["${AMPERSAND}"]\n    n_a["x"]\n    end\n`],
  ['cluster / bare numeric', `flowchart LR\n    subgraph sg_1["${BARE}"]\n    n_a["x"]\n    end\n`],
]

const sink = document.getElementById('sink') as HTMLElement
const results: Record<string, string> = { target: TARGET }

for (const [name, source] of cases) {
  try {
    await mermaid.parse(source)
    const { svg } = await mermaid.render(`probe-${name.replace(/\W/g, '')}`, source)
    sink.innerHTML = svg
    const element = name.startsWith('node')
      ? sink.querySelector('g.node')
      : sink.querySelector('g.cluster')
    results[name] = element?.textContent?.trim() ?? '(not found)'
  } catch (error) {
    results[name] = `PARSE FAILED: ${(error as Error).message.split('\n')[0]}`
  }
}

sink.innerHTML = ''
const out = document.getElementById('out') as HTMLElement
out.textContent = JSON.stringify(results, null, 2)
Object.assign(window as unknown as Record<string, unknown>, { probeResults: results })
