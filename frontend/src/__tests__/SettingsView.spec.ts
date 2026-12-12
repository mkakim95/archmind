import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import {
  getLlmSettings,
  listLlmModels,
  testLlmSettings,
  updateLlmSettings,
} from '@/api/settings'
import { ApiClientError } from '@/api/http'
import type {
  LlmProviderCapability,
  LlmSettingsField,
  LlmSettingsView,
} from '@/api/types'
import SettingsView from '@/views/SettingsView.vue'
import { deferred } from './fixtures'

vi.mock('@/api/settings', () => ({
  getLlmSettings: vi.fn(),
  listLlmModels: vi.fn(),
  testLlmSettings: vi.fn(),
  updateLlmSettings: vi.fn(),
}))

function field(overrides: Partial<LlmSettingsField> & Pick<LlmSettingsField, 'key' | 'label'>): LlmSettingsField {
  const { key, label, ...rest } = overrides
  return {
    key,
    label,
    hint: null,
    kind: 'TEXT',
    required: true,
    secret: false,
    defaultValue: '',
    placeholder: null,
    min: null,
    max: null,
    step: null,
    options: [],
    ...rest,
  }
}

const openAi: LlmProviderCapability = {
  id: 'openai',
  displayName: 'OpenAI',
  description: 'OpenAI API and compatible enterprise gateways.',
  documentationUrl: 'https://platform.openai.com/docs',
  fields: [
    field({
      key: 'baseUrl',
      label: 'Base URL',
      kind: 'URL',
      defaultValue: 'https://api.openai.com/v1',
    }),
    field({
      key: 'model',
      label: 'Model',
      defaultValue: 'gpt-5-mini',
      placeholder: 'gpt-5-mini',
    }),
    field({
      key: 'apiKey',
      label: 'API key',
      kind: 'PASSWORD',
      secret: true,
      defaultValue: null,
    }),
    field({
      key: 'timeoutSeconds',
      label: 'Timeout',
      kind: 'NUMBER',
      defaultValue: 30,
      min: 1,
      max: 300,
      step: 1,
    }),
  ],
}

const ollama: LlmProviderCapability = {
  id: 'ollama',
  displayName: 'Ollama',
  description: 'A locally hosted Ollama server.',
  documentationUrl: 'https://ollama.com/',
  fields: [
    field({
      key: 'baseUrl',
      label: 'Base URL',
      kind: 'URL',
      defaultValue: 'http://localhost:11434',
    }),
    field({
      key: 'model',
      label: 'Model',
      defaultValue: 'qwen3:8b',
    }),
  ],
}

function settings(overrides: Partial<LlmSettingsView> = {}): LlmSettingsView {
  return {
    configured: true,
    enabled: true,
    providerId: 'openai',
    values: {
      baseUrl: 'https://api.openai.com/v1',
      model: 'gpt-5-mini',
      timeoutSeconds: 45,
    },
    configuredSecretKeys: ['apiKey'],
    status: 'READY',
    version: 7,
    updatedAt: '2026-07-27T10:00:00Z',
    secretStorageAvailable: true,
    writeProtection: 'TOKEN_REQUIRED',
    providers: [openAi, ollama],
    ...overrides,
  }
}

function buttonWithText(wrapper: VueWrapper, text: string) {
  const button = wrapper.findAll('button').find((candidate) => candidate.text().includes(text))
  if (!button) throw new Error(`No button found containing ${text}`)
  return button
}

async function mountedSettings(current = settings()) {
  vi.mocked(getLlmSettings).mockResolvedValue(current)
  const wrapper = mount(SettingsView)
  await flushPromises()
  return wrapper
}

describe('SettingsView', () => {
  beforeEach(() => {
    vi.mocked(getLlmSettings).mockReset()
    vi.mocked(updateLlmSettings).mockReset()
    vi.mocked(testLlmSettings).mockReset()
    vi.mocked(listLlmModels).mockReset()
  })

  it('loads provider capabilities without ever hydrating the configured secret', async () => {
    const response = deferred<LlmSettingsView>()
    vi.mocked(getLlmSettings).mockReturnValue(response.promise)
    const wrapper = mount(SettingsView)

    expect(wrapper.text()).toContain('Loading model settings')
    response.resolve(settings())
    await flushPromises()

    expect(wrapper.get('h1').text()).toBe('Model settings')
    expect(wrapper.text()).toContain('OpenAI API and compatible enterprise gateways.')
    expect(wrapper.get<HTMLInputElement>('input[name="baseUrl"]').element.value).toBe(
      'https://api.openai.com/v1',
    )
    expect(wrapper.get<HTMLInputElement>('input[name="apiKey"]').element.value).toBe('')
    expect(wrapper.text()).toContain('A secret is already configured.')
    expect(wrapper.find('input[name="adminToken"]').exists()).toBe(true)
    expect(wrapper.html()).not.toContain('sk-existing')
  })

  it('keeps the saved provider distinct from edits and groups authorization with actions', async () => {
    const wrapper = await mountedSettings()
    await wrapper.get('select[name=providerId]').setValue('ollama')
    expect(wrapper.get('.settings-overview').text()).toContain('Saved configuration')
    expect(wrapper.get('.settings-overview').text()).toContain('OpenAI')
    expect(wrapper.get('#llm-provider-settings').text()).toContain('Ollama')
    const actions = wrapper.get('.settings-actions')
    expect(actions.find('[name=adminToken]').exists()).toBe(true)
    expect(actions.find('button[type=submit]').exists()).toBe(true)
  })

  it('keeps a blank configured secret and sends the admin token separately', async () => {
    const updated = settings({ version: 8 })
    vi.mocked(updateLlmSettings).mockResolvedValue(updated)
    const wrapper = await mountedSettings()

    await wrapper.get('input[name="adminToken"]').setValue('  admin-token  ')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(vi.mocked(updateLlmSettings)).toHaveBeenCalledWith(
      {
        version: 7,
        enabled: true,
        providerId: 'openai',
        values: {
          baseUrl: 'https://api.openai.com/v1',
          model: 'gpt-5-mini',
          timeoutSeconds: 45,
        },
        secrets: {},
        clearSecretKeys: [],
      },
      'admin-token',
    )
    expect(wrapper.get('.settings-actions').text()).toContain('The model settings were saved and applied.')
  })

  it('replaces or explicitly clears a secret instead of sending a mask', async () => {
    vi.mocked(updateLlmSettings).mockResolvedValue(settings({ version: 8 }))
    const replaceWrapper = await mountedSettings()
    await replaceWrapper.get('input[name="adminToken"]').setValue('admin-token')
    await replaceWrapper.get('input[name="apiKey"]').setValue('sk-new-key')
    await replaceWrapper.get('form').trigger('submit')
    await flushPromises()

    expect(vi.mocked(updateLlmSettings)).toHaveBeenLastCalledWith(
      expect.objectContaining({
        secrets: { apiKey: 'sk-new-key' },
        clearSecretKeys: [],
      }),
      'admin-token',
    )

    vi.mocked(updateLlmSettings).mockClear()
    const clearWrapper = await mountedSettings()
    await clearWrapper.get('input[name="adminToken"]').setValue('admin-token')
    await clearWrapper.get('input[name="enabled"]').setValue(false)
    await buttonWithText(clearWrapper, 'Remove').trigger('click')
    expect(clearWrapper.text()).toContain('The secret will be removed when you save.')
    await clearWrapper.get('form').trigger('submit')
    await flushPromises()

    expect(vi.mocked(updateLlmSettings)).toHaveBeenCalledWith(
      expect.objectContaining({
        secrets: {},
        clearSecretKeys: ['apiKey'],
      }),
      'admin-token',
    )
  })

  it('switches capabilities without leaking hidden provider values or secrets', async () => {
    vi.mocked(updateLlmSettings).mockResolvedValue(
      settings({
        providerId: 'ollama',
        values: { baseUrl: 'http://localhost:11434', model: 'qwen3:8b' },
        configuredSecretKeys: [],
        version: 8,
      }),
    )
    const wrapper = await mountedSettings()

    await wrapper.get('select[name="providerId"]').setValue('ollama')
    expect(wrapper.find('input[name="apiKey"]').exists()).toBe(false)
    expect(wrapper.get<HTMLInputElement>('input[name="baseUrl"]').element.value).toBe(
      'http://localhost:11434',
    )
    await wrapper.get('input[name="adminToken"]').setValue('admin-token')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(vi.mocked(updateLlmSettings)).toHaveBeenCalledWith(
      {
        version: 7,
        enabled: true,
        providerId: 'ollama',
        values: {
          baseUrl: 'http://localhost:11434',
          model: 'qwen3:8b',
        },
        secrets: {},
        clearSecretKeys: [],
      },
      'admin-token',
    )
  })

  it('renders unknown capability fields and accepts false for a generic required boolean', async () => {
    const corporate: LlmProviderCapability = {
      id: 'corporate-gateway',
      displayName: 'Corporate gateway',
      description: 'An internally supplied adapter.',
      documentationUrl: null,
      fields: [
        field({ key: 'endpoint', label: 'Gateway endpoint', kind: 'URL' }),
        field({
          key: 'region',
          label: 'Region',
          kind: 'SELECT',
          defaultValue: 'east',
          options: [
            { value: 'east', label: 'East' },
            { value: 'west', label: 'West' },
          ],
        }),
        field({
          key: 'auditMode',
          label: 'Audit mode',
          kind: 'BOOLEAN',
          defaultValue: true,
        }),
      ],
    }
    const wrapper = await mountedSettings(
      settings({
        configured: false,
        providerId: 'corporate-gateway',
        values: { endpoint: '', region: 'east', auditMode: true },
        configuredSecretKeys: [],
        providers: [corporate],
      }),
    )

    expect(wrapper.find('input[name="endpoint"]').exists()).toBe(true)
    expect(wrapper.find('select[name="region"]').exists()).toBe(true)
    expect(wrapper.find('input[name="auditMode"]').exists()).toBe(true)
    await wrapper.get('input[name="adminToken"]').setValue('admin-token')
    await wrapper.get('input[name="endpoint"]').setValue('file:///tmp/model')
    await wrapper.get('form').trigger('submit')

    expect(vi.mocked(updateLlmSettings)).not.toHaveBeenCalled()
    expect(wrapper.get('input[name="endpoint"]').attributes('aria-invalid')).toBe('true')
    expect(wrapper.text()).toContain('valid URL using HTTP or HTTPS')

    await wrapper.get('input[name="endpoint"]').setValue('https://llm.corp.example/v1')
    await wrapper.get('input[name="auditMode"]').setValue(false)
    await wrapper.get('form').trigger('submit')

    expect(vi.mocked(updateLlmSettings)).toHaveBeenCalledWith(
      expect.objectContaining({
        values: expect.objectContaining({ auditMode: false }),
      }),
      'admin-token',
    )
  })

  it('loads model suggestions into a datalist and tests the unsaved draft', async () => {
    vi.mocked(listLlmModels).mockResolvedValue({
      models: ['gpt-5-mini', 'gpt-5', 'gpt-5-mini'],
    })
    vi.mocked(testLlmSettings).mockResolvedValue({
      ok: true,
      latencyMillis: 84,
      message: 'Connected to OpenAI.',
    })
    const wrapper = await mountedSettings()
    await wrapper.get('input[name="adminToken"]').setValue('admin-token')

    await buttonWithText(wrapper, 'Load models').trigger('click')
    await flushPromises()

    expect(vi.mocked(listLlmModels)).toHaveBeenCalledWith(
      expect.objectContaining({ providerId: 'openai', secrets: {} }),
      'admin-token',
    )
    expect(
      wrapper.findAll<HTMLDataListElement>('datalist option').map((option) => option.attributes('value')),
    ).toEqual(['gpt-5', 'gpt-5-mini'])

    expect(wrapper.get('.model-feedback').text()).toContain('Models loaded: 2')
    await wrapper.get('input[name="model"]').setValue('gpt-5')
    await buttonWithText(wrapper, 'Test connection').trigger('click')
    await flushPromises()

    expect(vi.mocked(testLlmSettings)).toHaveBeenCalledWith(
      expect.objectContaining({
        values: expect.objectContaining({ model: 'gpt-5' }),
      }),
      'admin-token',
    )
    expect(wrapper.get('.settings-actions').text()).toContain('The connection works.')
    expect(wrapper.text()).toContain('Response time: 84 ms.')
    await wrapper.get('input[name=model]').setValue('changed-model')
    expect(wrapper.find('.settings-test-result').exists()).toBe(false)
  })

  it('shows nested backend field errors beside the dynamic field', async () => {
    vi.mocked(updateLlmSettings).mockRejectedValue(
      new ApiClientError(400, 'VALIDATION_ERROR', 'Check the provider settings.', {
        'values.baseUrl': 'The provider endpoint is not allowed.',
      }),
    )
    const wrapper = await mountedSettings()
    await wrapper.get('input[name="adminToken"]').setValue('admin-token')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.form-alert').text()).toBe('Check the provider settings.')
    expect(wrapper.text()).toContain('The provider endpoint is not allowed.')
    expect(wrapper.get('input[name="baseUrl"]').attributes('aria-invalid')).toBe('true')
  })

  it('hides the admin-token field for loopback-only writes', async () => {
    vi.mocked(testLlmSettings).mockResolvedValue({
      ok: true,
      latencyMillis: 10,
      message: 'Connected.',
    })
    const wrapper = await mountedSettings(settings({ writeProtection: 'LOOPBACK_ONLY' }))

    expect(wrapper.find('input[name="adminToken"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('Local host only')
    await buttonWithText(wrapper, 'Test connection').trigger('click')
    await flushPromises()

    expect(vi.mocked(testLlmSettings)).toHaveBeenCalledWith(expect.any(Object), '')
  })

  it('does not warn about secret storage for a provider without secret fields', async () => {
    const wrapper = await mountedSettings(
      settings({
        providerId: 'ollama',
        values: { baseUrl: 'http://localhost:11434', model: 'qwen3:8b' },
        configuredSecretKeys: [],
        secretStorageAvailable: false,
      }),
    )

    expect(wrapper.text()).not.toContain('Secret storage is unavailable.')

    const secretWrapper = await mountedSettings(settings({ secretStorageAvailable: false }))
    expect(secretWrapper.text()).toContain('Secret storage is unavailable.')
  })

  it('disables save, test, and model discovery when server-side writes are disabled', async () => {
    const wrapper = await mountedSettings(settings({ writeProtection: 'WRITE_DISABLED' }))

    expect(wrapper.text()).toContain('Changes disabled')
    expect(wrapper.text()).toContain('Configure ARCHMIND_SETTINGS_ADMIN_TOKEN')
    expect(buttonWithText(wrapper, 'Load models').attributes('disabled')).toBeDefined()
    expect(buttonWithText(wrapper, 'Test connection').attributes('disabled')).toBeDefined()
    expect(buttonWithText(wrapper, 'Save and apply').attributes('disabled')).toBeDefined()
  })
})
