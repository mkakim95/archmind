import { requestJson } from './http'
import type { AskChatRequest, ChatAnswer } from './types'

export function askChat(request: AskChatRequest): Promise<ChatAnswer> {
  return requestJson<ChatAnswer>('api/chat/messages', {
    method: 'POST',
    body: JSON.stringify(request),
  })
}
