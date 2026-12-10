import { afterEach, describe, expect, it, vi } from 'vitest'

import { askChat } from '@/api/chat'
import { ApiClientError } from '@/api/http'
import type { AskChatRequest } from '@/api/types'
import { setLocale } from '@/i18n'

const request: AskChatRequest = {
  question: 'Which services publish resource.changed?',
  serviceIds: ['orders'],
  responseLocale: 'ru',
}

afterEach(() => vi.unstubAllGlobals())

describe('chat API', () => {
  it('explains a throttled turn instead of showing a bare status code', async () => {
    setLocale('ru', false)

    const error = await refusal('CHAT_RATE_LIMITED')

    expect(error.status).toBe(429)
    expect(error.code).toBe('CHAT_RATE_LIMITED')
    expect(error.message).toContain('Слишком много запросов')
  })

  it('separates an exhausted deployment quota from one impatient client', async () => {
    setLocale('ru', false)

    const error = await refusal('CHAT_QUOTA_EXCEEDED')

    expect(error.code).toBe('CHAT_QUOTA_EXCEEDED')
    expect(error.message).toContain('Исчерпан общий лимит')
  })
})

async function refusal(code: string): Promise<ApiClientError> {
  const body = {
    timestamp: '2026-01-01T10:00:00Z',
    status: 429,
    code,
    message: 'Too many chat requests from this client',
    path: '/archmind/api/chat/messages',
    fieldErrors: {},
  }
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue(
      new Response(JSON.stringify(body), {
        status: 429,
        headers: { 'Content-Type': 'application/json', 'Retry-After': '60' },
      }),
    ),
  )

  try {
    await askChat(request)
  } catch (thrown) {
    expect(thrown).toBeInstanceOf(ApiClientError)
    return thrown as ApiClientError
  }
  throw new Error(`a ${code} response was expected to reject`)
}
