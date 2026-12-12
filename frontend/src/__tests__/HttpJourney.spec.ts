import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import HttpJourney from '@/components/HttpJourney.vue'
import { environmentDiagram } from '@/lib/environmentDiagram'

const steps = ['source', 'gateway', 'consumer'].map((serviceName, i) => ({
  serviceId: String(i), serviceName, method: 'GET', path: i ? '/api/resources/7' : '/edge/api/resources/7',
  evidence: [{ repositoryId: String(i), path: 'app.yml', startLine: 2, endLine: 3, commitSha: 'a'.repeat(40),
    analyzerName: 'http', analyzerVersion: '1', url: 'https://example.org/file' }],
}))

it('keeps source order and separate hops in reverse impact and diagram export', () => {
  const journey = { confirmed: true, reason: '', steps }
  const wrapper = mount(HttpJourney, { props: { journey } })
  expect(wrapper.text()).toMatch(/source.*gateway.*consumer/)
  expect(wrapper.findAll('a[target="_blank"]')).toHaveLength(3)
  const dot = environmentDiagram({ environment: 'stage', revision: '1', edges: [], coverage: [],
    inputs: [], journeys: [journey], nextCursor: null }, 'Declared', id => id)
  expect(dot).toContain('"service:0" -> "service:1"')
  expect(dot).toContain('"service:1" -> "service:2"')
  expect(dot).not.toContain('"service:0" -> "service:2"')
})

it('shows an unresolved reason without claiming a handler', () => {
  const journey = { confirmed: false, reason: 'AMBIGUOUS_ROUTE', steps: steps.slice(0, 2) }
  const wrapper = mount(HttpJourney, { props: { journey } })
  expect(wrapper.text()).toContain('AMBIGUOUS_ROUTE')
  expect(wrapper.text()).not.toContain('consumer')
})
