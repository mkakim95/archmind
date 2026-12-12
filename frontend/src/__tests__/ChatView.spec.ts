import { flushPromises, mount } from '@vue/test-utils'
import mermaid from 'mermaid'
import { defineComponent } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { askChat, getChatSession, listChatSessions } from '@/api/chat'
import { listServiceGroups } from '@/api/groups'
import { listScopeNeighbors } from '@/api/scope'
import { listServices } from '@/api/catalog'
import { setLocale } from '@/i18n'
import ChatView from '@/views/ChatView.vue'
import { catalogService, deferred, emptyDiagram, serviceGroup, sourceEvidence } from './fixtures'

vi.mock('@/api/chat', () => ({ askChat: vi.fn(), getChatSession: vi.fn(), listChatSessions: vi.fn() }))
vi.mock('vue-router', () => ({
  useRouter: () => ({
    push: vi.fn(),
    resolve: ({params}: {params: {sessionId: string}}) => ({ href: '#/chat/' + params.sessionId }),
  }),
}))
vi.mock('@/api/groups', () => ({ listServiceGroups: vi.fn() }))
vi.mock('@/api/scope', () => ({ listScopeNeighbors: vi.fn() }))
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
    sessionStorage.clear()
    vi.mocked(listServiceGroups).mockResolvedValue([])
    vi.mocked(listScopeNeighbors).mockResolvedValue([])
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

  it('restores an unsent question and its active services after leaving the page', async () => {
    const first = mount(ChatView, { global })
    await flushPromises()
    await first.get('input[value=orders]').setValue(true)
    await first.get('textarea').setValue('Which resources are shared?')
    first.unmount()
    const reopened = mount(ChatView, { global })
    await flushPromises()
    expect(reopened.get('textarea').element.value).toBe('Which resources are shared?')
    expect(reopened.get('input[value=orders]').element).toHaveProperty('checked', true)
  })

  it('removes a service from the composer and restores only the remaining selection with the draft', async () => {
    const wrapper = mount(ChatView, { global })
    await flushPromises()
    await wrapper.get('input[value=orders]').setValue(true)
    await wrapper.get('input[value=billing]').setValue(true)
    await wrapper.get('textarea').setValue('What endpoints are declared?')
    await wrapper.get('form button[aria-label="Remove Billing"]').trigger('click')
    expect(wrapper.get('input[value=billing]').element).toHaveProperty('checked', false)
    wrapper.unmount()

    const reopened = mount(ChatView, { global })
    await flushPromises()
    expect(reopened.get('textarea').element.value).toBe('What endpoints are declared?')
    expect(reopened.findAll('.service-option input:checked').map(el => el.attributes('value'))).toEqual(['orders'])
    await reopened.get('form button[aria-label="Remove Orders"]').trigger('click')
    expect(reopened.get('button[type=submit]').element).toHaveProperty('disabled', true)
    reopened.unmount()
  })

  it('switches between mobile panels and returns focus on Escape without losing selections', async () => {
    vi.stubGlobal('matchMedia', () => ({ matches: true, addEventListener() {}, removeEventListener() {} }))
    const wrapper = mount(ChatView, { global, attachTo: document.body })
    try {
      await flushPromises()
      const scope = wrapper.get('button[aria-controls="chat-services"]')
      const history = wrapper.get('button[aria-controls="chat-history"]')
      expect(wrapper.get('#chat-services').isVisible()).toBe(false)
      await scope.trigger('click')
      await wrapper.get('input[value=orders]').setValue(true)
      await history.trigger('click')
      expect(scope.attributes('aria-expanded')).toBe('false')
      expect(wrapper.get('#chat-services').isVisible()).toBe(false)
      expect(wrapper.get('#chat-history').isVisible()).toBe(true)
      await wrapper.get('#chat-history').trigger('keydown', { key: 'Escape' })
      expect(wrapper.get('#chat-history').isVisible()).toBe(false)
      expect(document.activeElement).toBe(history.element)
      await scope.trigger('click')
      expect(wrapper.get('input[value=orders]').element).toHaveProperty('checked', true)
    } finally {
      wrapper.unmount()
      vi.unstubAllGlobals()
    }
  })

  it('returns to the mobile question after editing a larger selection from the composer', async () => {
    vi.stubGlobal('matchMedia', () => ({ matches: true, addEventListener() {}, removeEventListener() {} }))
    const wrapper = mount(ChatView, { global, attachTo: document.body })
    try {
      await flushPromises()
      await wrapper.get('form .scope-add').trigger('click')
      expect(document.activeElement).toBe(wrapper.get('input[type=search]').element)
      await wrapper.get('.selector-actions button').trigger('click')
      await wrapper.get('#chat-services .scope-done').trigger('click')
      expect(wrapper.get('#chat-services').isVisible()).toBe(false)
      expect(document.activeElement).toBe(wrapper.get('textarea').element)
      expect(wrapper.get('form .scope-more').text()).toBe('+1')
      await wrapper.get('form .scope-more').trigger('click')
      expect(wrapper.get('#chat-services').isVisible()).toBe(true)
      expect(wrapper.findAll('.service-option input:checked')).toHaveLength(2)
    } finally {
      wrapper.unmount()
      vi.unstubAllGlobals()
    }
  })

  it('offers the catalog beside the question when there are no active services', async () => {
    vi.mocked(listServices).mockResolvedValue([])
    const wrapper = mount(ChatView, { global })
    await flushPromises()
    expect(wrapper.get('.question-composer').text()).toContain('Open service catalog')
  })

  it('selects a whole subtree during name search and keeps hidden members in the request', async () => {
    vi.mocked(listServiceGroups).mockResolvedValue([
      serviceGroup({ id: 'root' }), serviceGroup({ id: 'leaf', parentGroupId: 'root', name: 'Nested' }),
    ])
    vi.mocked(listServices).mockResolvedValue([
      catalogService({ id: 's1', name: 'Source', groupId: 'root' }),
      catalogService({ id: 's2', name: 'Consumer', groupId: 'leaf' }),
      catalogService({ id: 's3', active: false, groupId: 'leaf' }),
    ])
    const wrapper = mount(ChatView, { global })
    await flushPromises()
    await wrapper.get('input[type=search]').setValue('cOnSu')
    expect(wrapper.find('input[value=s1]').exists()).toBe(false)
    await wrapper.get('input[data-group=root]').setValue(true)
    await wrapper.get('input[type=search]').setValue('')
    expect(wrapper.findAll('.service-option input:checked')).toHaveLength(2)
    vi.mocked(askChat).mockReturnValueOnce(deferred<Awaited<ReturnType<typeof askChat>>>().promise)
    await wrapper.get('textarea').setValue('Which services interact?')
    await wrapper.get('form').trigger('submit')
    expect(askChat).toHaveBeenCalledWith(expect.objectContaining({ serviceIds: ['s1', 's2'] }))
  })

  it('adds name search matches without losing the current scope if groups cannot load', async () => {
    vi.mocked(listServices).mockResolvedValue([
      catalogService(), catalogService({ id: 'billing', name: 'Billing' }), catalogService({ id: 'other', name: 'Other' }),
    ])
    vi.mocked(listServiceGroups).mockRejectedValueOnce(new Error('offline'))
    const wrapper = mount(ChatView, { global })
    await flushPromises()
    await wrapper.get('input[value=orders]').setValue(true)
    await wrapper.get('input[type=search]').setValue('bill')
    await wrapper.get('.selector-actions button').trigger('click')
    await wrapper.get('input[type=search]').setValue('')
    expect(wrapper.findAll('.service-option input:checked')).toHaveLength(2)
    await wrapper.get('input[type=search]').setValue('missing')
    expect(wrapper.get('.selector-actions button').attributes('disabled')).toBeDefined()
  })

  it('keeps the existing selection if a whole group would exceed the limit', async () => {
    vi.mocked(listServiceGroups).mockResolvedValue([serviceGroup({ id: 'large' })])
    vi.mocked(listServices).mockResolvedValue([catalogService(), ...Array.from({length: 50},
      (_, i) => catalogService({id: String(i), groupId: 'large'}))])
    const wrapper = mount(ChatView, {global})
    await flushPromises()
    await wrapper.get('input[value=orders]').setValue(true)
    await wrapper.get('input[data-group=large]').setValue(true)
    expect(wrapper.findAll('.service-option input:checked')).toHaveLength(1)
    expect(wrapper.get('input[value=orders]').element).toHaveProperty('checked', true)
    expect(wrapper.get('[role=status].scope-notice').text()).toContain('50')
  })

  it('adds a suggested neighbor only on request and ignores late results for an old scope', async () => {
    const old = deferred<Awaited<ReturnType<typeof listScopeNeighbors>>>()
    vi.mocked(listScopeNeighbors).mockReturnValueOnce(old.promise).mockResolvedValueOnce([{
      serviceId: 'orders', selectedServiceId: 'billing', resourceName: 'resource.changed',
      selectedInteractionId: 'from', neighborInteractionId: 'to',
    }])
    const wrapper = mount(ChatView, { global })
    await flushPromises()
    await wrapper.get('input[value=orders]').setValue(true)
    await vi.waitFor(() => expect(listScopeNeighbors).toHaveBeenCalledTimes(1))
    await wrapper.get('input[value=orders]').setValue(false)
    await wrapper.get('input[value=billing]').setValue(true)
    await vi.waitFor(() => expect(wrapper.find('.scope-neighbor').exists()).toBe(true))
    old.resolve([])
    await flushPromises()
    expect(wrapper.get('.scope-neighbor').text()).toContain('resource.changed')
    expect(wrapper.findAll('.service-option input:checked')).toHaveLength(1)
    await wrapper.get('.scope-neighbor').trigger('click')
    expect(wrapper.findAll('.service-option input:checked')).toHaveLength(2)
  })

  it('restores a named preset after reopening and drops services that became inactive', async () => {
    const wrapper = mount(ChatView, { global })
    await flushPromises()
    await wrapper.get('input[value=orders]').setValue(true)
    await wrapper.get('input[value=billing]').setValue(true)
    await wrapper.get('input.scope-preset-name').setValue('Review')
    await wrapper.get('button.scope-preset-save').trigger('click')
    wrapper.unmount()
    vi.mocked(listServices).mockResolvedValue([catalogService(), catalogService({id: 'billing', active: false})])
    const reopened = mount(ChatView, { global })
    await flushPromises()
    await reopened.get('button.scope-preset-apply').trigger('click')
    expect(reopened.findAll('.service-option input:checked').map(el => el.attributes('value'))).toEqual(['orders'])
    await reopened.get('button.scope-preset-delete').trigger('click')
    expect(reopened.find('.scope-preset-apply').exists()).toBe(false)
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
    expect(writeText).toHaveBeenLastCalledWith(expect.stringContaining(markdown + ' [1]'))
    expect(writeText).toHaveBeenLastCalledWith(expect.stringContaining(evidence.url))
    expect(wrapper.get('.chat-question').text()).toContain('Billing')
    await wrapper.get('input[value=billing]').setValue(false)
    expect(wrapper.get('.chat-question').text()).toContain('Billing')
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

  it('explains a refusal and keeps scoped observations outside the verified answer', async () => {
    const evidence = sourceEvidence({ confidence: 0.55 })
    vi.mocked(askChat).mockResolvedValue({
      sessionId: 'session', messageId: 'reply', mode: 'DIRECT', status: 'INSUFFICIENT_DATA',
      answer: '', evidence: [], diagram: null,
      diagnostics: {
        reason: 'LOW_CONFIDENCE', selectedServiceCount: 2, minimumConfidence: 0.6,
        indexingIssues: [{ serviceId: 'billing', name: 'Billing', status: 'NOT_INDEXED' }],
        observations: [{ kind: 'DYNAMIC_TARGET', label: 'sendResource', source: evidence }],
      },
    })
    const wrapper = mount(ChatView, { global })
    await flushPromises()
    await wrapper.get('input[value=orders]').setValue(true)
    await wrapper.get('input[value=billing]').setValue(true)
    await wrapper.get('textarea').setValue('Where does this call go?')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    const panel = wrapper.get('.answer-panel')
    expect(panel.text()).toContain('60%')
    expect(panel.text()).toContain('2')
    expect(panel.text()).toContain('Billing')
    expect(panel.text()).toContain('NOT_INDEXED')
    const observations = panel.get('details')
    expect(observations.attributes('open')).toBeUndefined()
    expect(observations.get('summary').text()).toContain('Unconfirmed observations')
    expect(observations.text()).toContain('sendResource')
    expect(observations.get('a').attributes('href')).toBe(evidence.url)
    expect(panel.get('.answer-text').text()).toBe('Insufficient data for a verified answer.')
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
