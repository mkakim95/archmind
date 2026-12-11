import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import ChatReply from '@/components/ChatReply.vue'
import OdometerNumber from '@/components/OdometerNumber.vue'
import { sourceEvidence } from './fixtures'

describe('Editorial UI components', () => {
  it('rolls odometer digits while keeping DOM text strictly equal to the value', async () => {
    const wrapper = mount(OdometerNumber, { props: { value: 4 } })
    expect(wrapper.text()).toBe('4')

    await wrapper.setProps({ value: 12 })
    expect(wrapper.text()).toBe('12')
    const rollingSlots = wrapper.findAll('.odometer__slot--rolling')
    expect(rollingSlots.length).toBeGreaterThan(0)
  })

  it('shows a floating Tufte evidence preview card when hovering a footnote citation', async () => {
    const evidence = sourceEvidence()
    const wrapper = mount(ChatReply, {
      props: {
        message: {
          id: 'msg-1',
          role: 'ASSISTANT',
          content: 'Source publishes events.',
          mode: 'LLM',
          status: 'ANSWERED',
          selectedServiceIds: ['orders'],
          evidence: [evidence],
          details: {
            diagram: null,
            passages: [{ text: 'Source publishes events.', evidenceIds: [evidence.id] }],
          },
        },
      },
      global: {
        stubs: {
          MermaidDiagram: true,
        },
      },
    })

    expect(wrapper.find('.tufte-footnote-card').exists()).toBe(false)

    const footnote = wrapper.get('button.chat-footnote')
    await footnote.trigger('mouseover')

    const card = wrapper.get('.tufte-footnote-card')
    expect(card.text()).toContain('#1')
    expect(card.text()).toContain(evidence.repository)
    expect(card.text()).toContain(evidence.filePath)

    await footnote.trigger('mouseout')
    expect(wrapper.find('.tufte-footnote-card').exists()).toBe(false)
  })
})
