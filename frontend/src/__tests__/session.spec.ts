import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getSession, signOut as requestSignOut } from '@/api/auth'
import { ApiClientError, requestJson } from '@/api/http'
import { safeRedirect } from '@/auth/redirect'
import { authenticated, ensureSession, forgetSession, setSession, signedInAs, signOut } from '@/auth/session'

vi.mock('@/api/auth', () => ({
  signIn: vi.fn(),
  signOut: vi.fn(),
  getSession: vi.fn(),
}))

const getSessionMock = vi.mocked(getSession)
const signOutMock = vi.mocked(requestSignOut)

beforeEach(() => {
  setSession(null)
})

describe('session store', () => {
  it('asks the backend once and reuses the answer', async () => {
    getSessionMock.mockResolvedValue({ authenticated: true, username: 'admin', expiresAt: null })

    await ensureSession()
    await ensureSession()

    expect(getSessionMock).toHaveBeenCalledTimes(1)
    expect(authenticated.value).toBe(true)
    expect(signedInAs.value).toBe('admin')
  })

  it('shares one probe between navigations that start together', async () => {
    getSessionMock.mockResolvedValue({ authenticated: true, username: 'admin', expiresAt: null })

    await Promise.all([ensureSession(), ensureSession(), ensureSession()])

    expect(getSessionMock).toHaveBeenCalledTimes(1)
  })

  it('reads a refused probe as nobody being signed in', async () => {
    getSessionMock.mockRejectedValue(new ApiClientError(401, 'AUTH_REQUIRED', 'Sign in to use ArchMind'))

    await ensureSession()

    expect(authenticated.value).toBe(false)
    expect(signedInAs.value).toBeNull()
  })

  it('forgets the session when any request comes back unauthorized', async () => {
    setSession({ authenticated: true, username: 'admin', expiresAt: null })
    const response = new Response('{"code":"AUTH_REQUIRED"}', {
      status: 401,
      headers: { 'Content-Type': 'application/json' },
    })
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(response)

    await expect(requestJson('api/services')).rejects.toBeInstanceOf(ApiClientError)

    expect(authenticated.value).toBe(false)
  })

  it('sends the session cookie with every request', async () => {
    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValue(new Response('[]', { status: 200, headers: { 'Content-Type': 'application/json' } }))

    await requestJson('api/services')

    expect(fetchSpy.mock.calls[0]?.[1]).toMatchObject({ credentials: 'same-origin' })
  })

  it('drops the session locally even when sign-out never reaches the backend', async () => {
    setSession({ authenticated: true, username: 'admin', expiresAt: null })
    signOutMock.mockRejectedValue(new ApiClientError(0, 'NETWORK_ERROR', 'offline'))

    await expect(signOut()).rejects.toBeInstanceOf(ApiClientError)

    expect(authenticated.value).toBe(false)
  })

  it('drops the session on request without calling the backend', () => {
    setSession({ authenticated: true, username: 'admin', expiresAt: null })

    forgetSession()

    expect(authenticated.value).toBe(false)
    expect(signOutMock).not.toHaveBeenCalled()
  })
})

describe('safeRedirect', () => {
  it('keeps an in-application path', () => {
    expect(safeRedirect('/services/orders')).toBe('/services/orders')
    expect(safeRedirect('/chat?scope=all')).toBe('/chat?scope=all')
  })

  it('refuses anything that could leave the application', () => {
    expect(safeRedirect('//evil.test/steal')).toBeNull()
    expect(safeRedirect('https://evil.test')).toBeNull()
    expect(safeRedirect('javascript:alert(1)')).toBeNull()
    expect(safeRedirect('services/orders')).toBeNull()
  })

  it('refuses to loop back to the sign-in page', () => {
    expect(safeRedirect('/login')).toBeNull()
    expect(safeRedirect('/login?redirect=/chat')).toBeNull()
  })

  it('ignores a query parameter that is not a single string', () => {
    expect(safeRedirect(undefined)).toBeNull()
    expect(safeRedirect(['/chat', '/services'])).toBeNull()
  })
})
