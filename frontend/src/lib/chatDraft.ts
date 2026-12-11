import { signedInAs } from '@/auth/session'

interface ChatDraft {
  question: string
  serviceIds: string[]
}

export function chatDraftKey(sessionId?: string) {
  return 'archmind.chat.draft.' + JSON.stringify([signedInAs.value, sessionId || null])
}

export function readChatDraft(key: string): ChatDraft | null {
  try {
    const draft = JSON.parse(window.sessionStorage.getItem(key) ?? 'null')
    if (typeof draft?.question === 'string' && Array.isArray(draft.serviceIds)
        && draft.serviceIds.every((id: unknown) => typeof id === 'string')) return draft
  } catch {
    // The composer still works when tab storage is unavailable.
  }
  return null
}

export function writeChatDraft(key: string, draft: ChatDraft | null) {
  try {
    if (draft) window.sessionStorage.setItem(key, JSON.stringify(draft))
    else window.sessionStorage.removeItem(key)
  } catch {
    // Keep the current in-memory question editable.
  }
}
