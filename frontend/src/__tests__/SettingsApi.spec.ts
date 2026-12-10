import { afterEach, describe, expect, it, vi } from 'vitest'

import {
  getLlmSettings,
  listLlmModels,
  testLlmSettings,
  updateLlmSettings,
} from '@/api/settings'
import type { UpdateLlmSettingsRequest } from '@/api/types'

const request: UpdateLlmSettingsRequest = {
  version: 3,
  enabled: true,
  providerId: 'ollama',
  values: { baseUrl: 'http://localhost:11434', model: 'qwen3:8b' },
  secrets: {},
  clearSecretKeys: [],
}

afterEach(() => vi.unstubAllGlobals())

describe('settings API', () => {
  it('uses context-relative paths and sends the write token only as a header', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse(settingsResponse()))
      .mockResolvedValueOnce(jsonResponse({ ok: true, latencyMillis: 12, message: 'ok' }))
      .mockResolvedValueOnce(jsonResponse({ models: ['qwen3:8b'] }))
    vi.stubGlobal('fetch', fetchMock)

    await updateLlmSettings(request, '  admin-token  ')
    await testLlmSettings(request, 'admin-token')
    await listLlmModels(request, 'admin-token')

    expect(fetchMock).toHaveBeenCalledTimes(3)
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      'api/settings/llm',
      'api/settings/llm/test',
      'api/settings/llm/models',
    ])
    fetchMock.mock.calls.forEach(([, init]) => {
      const headers = new Headers((init as RequestInit).headers)
      expect(headers.get('X-ArchMind-Settings-Token')).toBe('admin-token')
      expect(String((init as RequestInit).body)).not.toContain('admin-token')
    })
  })

  it('keeps GET public and omits a blank write-token header', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse(settingsResponse()))
      .mockResolvedValueOnce(jsonResponse(settingsResponse()))
    vi.stubGlobal('fetch', fetchMock)

    await getLlmSettings()
    await updateLlmSettings(request, '   ')

    const [getUrl, getInit] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(getUrl).toBe('api/settings/llm')
    expect(getInit.method).toBeUndefined()
    expect(new Headers(getInit.headers).has('X-ArchMind-Settings-Token')).toBe(false)

    const [, putInit] = fetchMock.mock.calls[1] as [string, RequestInit]
    expect(new Headers(putInit.headers).has('X-ArchMind-Settings-Token')).toBe(false)
  })
})

function jsonResponse(body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  })
}

function settingsResponse() {
  return {
    configured: true,
    enabled: true,
    providerId: 'ollama',
    values: request.values,
    configuredSecretKeys: [],
    status: 'READY',
    version: 3,
    updatedAt: '2026-07-27T10:00:00Z',
    secretStorageAvailable: true,
    writeProtection: 'LOOPBACK_ONLY',
    providers: [],
  }
}
