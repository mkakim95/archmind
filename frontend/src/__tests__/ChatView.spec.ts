import { flushPromises, mount } from '@vue/test-utils'
import mermaid from 'mermaid'
import { defineComponent } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { askChat, getChatSession, listChatSessions } from '@/api/chat'
import { listServices } from '@/api/catalog'
import { setLocale } from '@/i18n'
import ChatView from '@/views/ChatView.vue'
import { catalogService, deferred, emptyDiagram, sourceEvidence } from './fixtures'

vi.mock('@/api/chat', () => ({ askChat: vi.fn(), getChatSession: vi.fn(), listChatSessions: vi.fn() }))
vi.mock('vue-router', () => ({
  useRouter: () => ({
    push: vi.fn(),
    resolve: ({params}: {params: {sessionId: string}}) => ({ href: '#/chat/' + params.sessionId }),
  }),
}))
vi.mock('@/api/catalog', () => ({ listServices: vi.fn() }))
vi.mock('mermaid', () => ({
  default: {
    initialize: vi.fn(),
    parse: vi.fn(),
    render: vi.fn(),
  },
}))

const MermaidDiagramStub = defineComponent({
  props: ['diagram'],
  template: '<div data-testid="mermaid-diagram">{{ diagram.mermaid }}</div>',
})

const global = {
  stubs: {
    RouterLink: { template: '<a><slot /></a>' },
    MermaidDiagram: MermaidDiagramStub,
  },
}

describe('ChatView', () => {
  beforeEach(() => {
    vi.mocked(listChatSessions).mockResolvedValue([])
    vi.mocked(listServices).mockResolvedValue([
      catalogService(),
      catalogService({
        id: 'billing',
        name: 'Billing',
        repositoryUrl: 'https://gitlab.example.com/platform/billing.git',
        providerProjectId: 102,
      }),
      catalogService({ id: 'legacy', name: 'Legacy', active: false }),
    ])
  })

  it('keeps the area below the composer empty before the first question', async () => {
    const wrapper = mount(ChatView, { global })
    await flushPromises()

    expect(wrapper.find('.answer-panel').exists()).toBe(false)
    expect(wrapper.find('.answer-loading').exists()).toBe(false)
    expect(wrapper.find('.chat-onboarding').exists()).toBe(false)
  })

  it('asks across selected services and keeps answer, evidence link, and verified diagram visible', async () => {
    const response = deferred<Awaited<ReturnType<typeof askChat>>>()
    vi.mocked(askChat).mockReturnValue(response.promise)
    const wrapper = mount(ChatView, { global })
    await flushPromises()

    expect(wrapper.text()).toContain('Orders')
    expect(wrapper.text()).toContain('Billing')
    expect(wrapper.text()).not.toContain('Legacy')

    const checkboxes = wrapper.findAll<HTMLInputElement>('input[type="checkbox"]')
    await checkboxes[0]!.setValue(true)
    await checkboxes[1]!.setValue(true)
    await wrapper.get('textarea').setValue('How does checkout call billing?')
    await wrapper.get('form').trigger('submit')

    expect(vi.mocked(askChat)).toHaveBeenCalledWith({
      sessionId: undefined,
      question: 'How does checkout call billing?',
      serviceIds: ['orders', 'billing'],
      responseLocale: 'en',
    })
    expect(wrapper.text()).toContain('Finding evidence…')

    const evidence = sourceEvidence()
    response.resolve({
      sessionId: 'session-1',
      messageId: 'message-1',
      mode: 'LLM',
      status: 'ANSWERED',
      answer: 'Orders calls Billing over HTTP after checkout.',
      evidence: [evidence],
      diagram: emptyDiagram(),
    })
    await flushPromises()

    expect(wrapper.text()).toContain('Orders calls Billing over HTTP after checkout.')
    expect(wrapper.text()).toContain('platform/orders')
    expect(wrapper.text()).toContain('src/main/java/OrdersController.java')
    expect(wrapper.text()).toContain('Lines 41–47')
    expect(wrapper.text()).toContain('96% confidence')
    const sourceLink = wrapper.get<HTMLAnchorElement>('a.source-link')
    expect(sourceLink.attributes('href')).toBe(evidence.url)
    expect(sourceLink.attributes('target')).toBe('_blank')
    expect(sourceLink.attributes('rel')).toBe('noopener noreferrer')
    expect(wrapper.get('[data-testid="mermaid-diagram"]').text()).toContain('orders --> billing')
    const followUp = deferred<Awaited<ReturnType<typeof askChat>>>()
    vi.mocked(askChat).mockReturnValueOnce(followUp.promise)
    await wrapper.get('textarea').setValue('Which fields does it use?')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.text()).toContain('How does checkout call billing?')
    expect(wrapper.text()).toContain('Orders calls Billing over HTTP after checkout.')
    expect(askChat).toHaveBeenLastCalledWith(expect.objectContaining({sessionId: 'session-1'}))
    followUp.resolve({ sessionId: 'session-1', messageId: 'next', mode: 'DIRECT',
      status: 'ANSWERED', answer: 'The field is resourceId.', evidence: [evidence], diagram: null })
    await flushPromises()
    expect(wrapper.findAll('.answer-panel')).toHaveLength(2)
    expect(wrapper.findAll('.chat-question p').map(el => el.text())).toEqual([
      'How does checkout call billing?', 'Which fields does it use?',
    ])

  })

  it('opens shared history, restores the latest scope and follows only validated footnotes', async () => {
    const evidence = sourceEvidence()
    const markdown = '**Published** by `Source`. <img src="ignored" />'
    const summary = {sessionId: 'saved', title: 'Saved conversation', updatedAt: '2026-01-01'}
    vi.mocked(listChatSessions).mockResolvedValue([summary])
    vi.mocked(getChatSession).mockResolvedValue({
      ...summary, status: 'ACTIVE', selectedServiceIds: ['orders', 'billing'],
      messages: [
        { id: 'q', role: 'USER', content: 'Who publishes it?', selectedServiceIds: ['billing'], evidence: [] },
        { id: 'a', role: 'ASSISTANT', content: markdown, mode: 'LLM', status: 'ANSWERED',
          selectedServiceIds: [], evidence: [evidence], details: { diagram: null,
            passages: [{text: markdown, evidenceIds: [evidence.id, 'missing-id']}] } },
      ],
    })
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', {value: {writeText}, configurable: true})
    const wrapper = mount(ChatView, { global, props: {sessionId: 'saved'}, attachTo: document.body })
    await flushPromises()
    expect(getChatSession).toHaveBeenCalledWith('saved')
    expect(wrapper.findAll('input:checked').map(el => (el.element as HTMLInputElement).value)).toEqual(['billing'])
    expect(wrapper.get('.chat-sessions').text()).toContain('Saved conversation')
    expect(wrapper.get('.chat-markdown strong').text()).toBe('Published')
    expect(wrapper.find('.chat-markdown img').exists()).toBe(false)
    expect(wrapper.findAll('.chat-footnote')).toHaveLength(1)
    await wrapper.get('.chat-footnote').trigger('click')
    expect(document.activeElement).toBe(wrapper.get('.evidence-card').element)
    await wrapper.findAll('button').find(b => b.text() === 'Copy session link')!.trigger('click')
    expect(writeText).toHaveBeenLastCalledWith(expect.stringContaining('#/chat/saved'))
    await wrapper.findAll('button').find(b => b.text() === 'Copy answer')!.trigger('click')
    expect(writeText).toHaveBeenLastCalledWith(markdown + ' [1]')
    wrapper.unmount()
  })

  it('shows the exact refusal and does not render evidence or a diagram when none is returned', async () => {
    vi.mocked(askChat).mockResolvedValue({
      sessionId: 'session-2',
      messageId: 'message-2',
      mode: 'DIRECT',
      status: 'INSUFFICIENT_DATA',
      answer: 'Backend wording must not leak into the refusal.',
      evidence: [],
      diagram: null,
    })
    const wrapper = mount(ChatView, { global })
    await flushPromises()

    await wrapper.find<HTMLInputElement>('input[type="checkbox"]').setValue(true)
    await wrapper.get('textarea').setValue('Which unknown system owns refunds?')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.text()).toContain('Insufficient data for a verified answer.')
    expect(wrapper.text()).not.toContain('Backend wording must not leak')
    expect(wrapper.text()).not.toContain('Source evidence')
    expect(wrapper.find('[data-testid="mermaid-diagram"]').exists()).toBe(false)
  })

  it('sends the selected interface locale as the response language', async () => {
    setLocale('ru', false)
    const response = deferred<Awaited<ReturnType<typeof askChat>>>()
    vi.mocked(askChat).mockReturnValue(response.promise)
    const wrapper = mount(ChatView, { global })
    await flushPromises()

    await wrapper.find<HTMLInputElement>('input[type="checkbox"]').setValue(true)
    await wrapper.get('textarea').setValue('Что делает сервис?')
    await wrapper.get('form').trigger('submit')

    expect(vi.mocked(askChat)).toHaveBeenCalledWith(
      expect.objectContaining({
        question: 'Что делает сервис?',
        responseLocale: 'ru',
      }),
    )
  })

  it('keeps the answer and evidence visible when verified Mermaid rendering fails', async () => {
    vi.mocked(mermaid.parse).mockRejectedValue(new Error('Invalid verified Mermaid'))
    const evidence = sourceEvidence()
    vi.mocked(askChat).mockResolvedValue({
      sessionId: 'session-3',
      messageId: 'message-3',
      mode: 'LLM',
      status: 'ANSWERED',
      answer: 'The textual architecture answer is still valid.',
      evidence: [evidence],
      diagram: emptyDiagram(),
    })
    const wrapper = mount(ChatView, {
      global: { stubs: { RouterLink: { template: '<a><slot /></a>' } } },
    })
    await flushPromises()

    await wrapper.find<HTMLInputElement>('input[type="checkbox"]').setValue(true)
    await wrapper.get('textarea').setValue('Draw the architecture')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    await flushPromises()

    expect(vi.mocked(mermaid.parse)).toHaveBeenCalled()
    expect(wrapper.text()).toContain('The textual architecture answer is still valid.')
    expect(wrapper.text()).toContain('src/main/java/OrdersController.java')
    expect(wrapper.get('.diagram-state--error').text()).toContain(
      'The verified diagram could not be rendered.',
    )
    expect(wrapper.get('.diagram-state--error').text()).toContain(
      'The answer and its source evidence are still available above.',
    )
  })
})
