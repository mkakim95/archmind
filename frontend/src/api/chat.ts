import { requestJson } from './http'
import type { AskChatRequest, ChatAnswer, ChatSessionHistory, ChatSessionSummary } from './types'

export function askChat(request: AskChatRequest): Promise<ChatAnswer> {
  return requestJson<ChatAnswer>('api/chat/messages', {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export function listChatSessions(offset = 0, limit = 30): Promise<ChatSessionSummary[]> {
  return requestJson(`api/chat/sessions?offset=${offset}&limit=${limit}`)
}

export function getChatSession(id: string): Promise<ChatSessionHistory> {
  return requestJson(`api/chat/sessions/${encodeURIComponent(id)}`)
}
