import { requestJson } from './http'
import type { SessionView } from './types'

const AUTH_PATH = 'api/auth'

export function signIn(username: string, password: string): Promise<SessionView> {
  return requestJson<SessionView>(`${AUTH_PATH}/login`, {
    method: 'POST',
    body: JSON.stringify({ username, password }),
  })
}

export function signOut(): Promise<SessionView> {
  return requestJson<SessionView>(`${AUTH_PATH}/logout`, { method: 'POST' })
}

export function getSession(): Promise<SessionView> {
  return requestJson<SessionView>(`${AUTH_PATH}/session`)
}
