import type { EnvironmentPage } from '@/api/environments'

// Keep the source chain for each edge in the DOT file. Repository values only
// appear as quoted strings or single-line JSON comments.
export function environmentDiagram(result: EnvironmentPage, title: string, serviceName: (id: string) => string) {
  const quote = JSON.stringify
  const lines = ['digraph G {', '  rankdir=LR;',
    '  label=' + quote([title, result.environment, result.revision].join(' · ')) + ';',
    '  // ' + quote({ inputs: result.inputs, coverage: result.coverage })]
  for (const edge of result.edges) {
    lines.push('  // ' + quote(edge))
    const source = quote('service:' + edge.serviceId)
    const target = quote('destination:' + edge.destination)
    lines.push('  ' + source + ' [label=' + quote(serviceName(edge.serviceId)) + '];',
      '  ' + target + ' [label=' + quote(edge.destination) + '];',
      '  ' + source + ' -> ' + target + ' [label=' + quote(edge.property) + '];')
  }
  return [...lines, '}', ''].join('\n')
}
