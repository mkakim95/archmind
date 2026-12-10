import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { signIn } from '@/api/auth'
import { ApiClientError } from '@/api/http'
import { authenticated, setSession } from '@/auth/session'
import { setLocale } from '@/i18n'
import LoginView from '@/views/LoginView.vue'

const routerReplace = vi.hoisted(() => vi.fn())
const currentQuery = vi.hoisted(() => ({ value: {} as Record<string, unknown> }))

vi.mock('vue-router', () => ({
  useRoute: () => ({ query: currentQuery.value }),
  useRouter: () => ({ replace: routerReplace }),
}))
vi.mock('@/api/auth', () => ({
  signIn: vi.fn(),
  signOut: vi.fn(),
  getSession: vi.fn(),
}))

const signInMock = vi.mocked(signIn)

beforeEach(() => {
  currentQuery.value = {}
  setSession(null)
})

describe('LoginView', () => {
  it('signs in with the entered credentials and lands on the chat', async () => {
    signInMock.mockResolvedValue({ authenticated: true, username: 'admin', expiresAt: null })
    const wrapper = mount(LoginView)

    await wrapper.get('input[name="username"]').setValue('admin')
    await wrapper.get('input[name="password"]').setValue('123')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(signInMock).toHaveBeenCalledWith('admin', '123')
    expect(authenticated.value).toBe(true)
    expect(routerReplace).toHaveBeenCalledWith({ name: 'chat' })
  })

  it('returns to the page that required a session', async () => {
    signInMock.mockResolvedValue({ authenticated: true, username: 'admin', expiresAt: null })
    currentQuery.value = { redirect: '/services/orders' }
    const wrapper = mount(LoginView)

    await wrapper.get('input[name="username"]').setValue('admin')
    await wrapper.get('input[name="password"]').setValue('123')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(routerReplace).toHaveBeenCalledWith('/services/orders')
  })

  it('ignores a redirect that would leave the application', async () => {
    signInMock.mockResolvedValue({ authenticated: true, username: 'admin', expiresAt: null })
    currentQuery.value = { redirect: '//evil.test/steal' }
    const wrapper = mount(LoginView)

    await wrapper.get('input[name="username"]').setValue('admin')
    await wrapper.get('input[name="password"]').setValue('123')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(routerReplace).toHaveBeenCalledWith({ name: 'chat' })
  })

  it('reports what the backend said about a rejected credential', async () => {
    setLocale('en', false)
    signInMock.mockRejectedValue(
      new ApiClientError(401, 'AUTH_INVALID_CREDENTIALS', 'Incorrect username or password'),
    )
    const wrapper = mount(LoginView)

    await wrapper.get('input[name="username"]').setValue('admin')
    await wrapper.get('input[name="password"]').setValue('wrong')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('.form-alert').text()).toBe('Incorrect username or password')
    expect(routerReplace).not.toHaveBeenCalled()
    expect(authenticated.value).toBe(false)
  })

  it('asks for both fields before calling the backend', async () => {
    setLocale('en', false)
    const wrapper = mount(LoginView)

    await wrapper.get('input[name="username"]').setValue('admin')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(signInMock).not.toHaveBeenCalled()
    expect(wrapper.get('.form-alert').text()).toBe('Enter a username and a password')
  })

  it('keeps the password masked until the operator asks to see it', async () => {
    const wrapper = mount(LoginView)
    const password = wrapper.get('input[name="password"]')

    expect(password.attributes('type')).toBe('password')

    await wrapper.get('.login__reveal').trigger('click')

    expect(wrapper.get('input[name="password"]').attributes('type')).toBe('text')
  })

  it('clears the password out of the component once it has been spent', async () => {
    signInMock.mockResolvedValue({ authenticated: true, username: 'admin', expiresAt: null })
    const wrapper = mount(LoginView)

    await wrapper.get('input[name="username"]').setValue('admin')
    await wrapper.get('input[name="password"]').setValue('123')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect((wrapper.get('input[name="password"]').element as HTMLInputElement).value).toBe('')
  })
})
