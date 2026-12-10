import { mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import App from '@/App.vue'
import { setSession } from '@/auth/session'
import { setLocale } from '@/i18n'
import router from '@/router'
import { setThemePreference, themePreference } from '@/theme'

const currentRoute = vi.hoisted(() => ({ name: 'chat' as string }))
const routerReplace = vi.hoisted(() => vi.fn())

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('vue-router')>()),
  useRoute: () => currentRoute,
  useRouter: () => ({ replace: routerReplace }),
}))
vi.mock('@/api/auth', () => ({
  signIn: vi.fn(),
  signOut: vi.fn().mockResolvedValue({ authenticated: false, username: null, expiresAt: null }),
  getSession: vi.fn(),
}))

beforeEach(() => {
  currentRoute.name = 'chat'
  setSession({ authenticated: true, username: 'admin', expiresAt: null })
})

describe('App header', () => {
  it('renders Russian navigation with settings in the right corner', () => {
    setLocale('ru', false)
    const wrapper = mount(App, {
      global: {
        stubs: {
          RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
          RouterView: { template: '<div />' },
        },
      },
    })

    expect(wrapper.text()).toContain('Чат')
    expect(wrapper.text()).toContain('Сервисы')
    expect(wrapper.text()).toContain('Настройки')
    const settingsLink = wrapper.get('.header-actions a[href="/settings"]')
    expect(settingsLink.attributes('href')).toBe('/settings')
    expect(settingsLink.attributes('aria-label')).toBe('Настройки')
    expect(settingsLink.attributes('title')).toBe('Настройки')
    expect(settingsLink.find('svg.settings-link__icon').exists()).toBe(true)
    expect(wrapper.find('nav a[href="/settings"]').exists()).toBe(false)
    expect(wrapper.find('.language-switch').exists()).toBe(false)
    expect(router.resolve('/settings').name).toBe('settings')
    expect(wrapper.find('.brand-mark img').exists()).toBe(true)
    expect(document.documentElement.lang).toBe('ru')
  })

  it('opens global fact search from the keyboard without entering chat', async () => {
    const wrapper = mountApp()
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'k', metaKey: true, cancelable: true }))
    await wrapper.vm.$nextTick()
    const search = wrapper.get('dialog[open] input[type="search"]')
    await search.setValue('resource')
    await search.trigger('keydown', { key: 'Escape' })
    expect(wrapper.find('dialog[open]').exists()).toBe(false)
  })

  it('offers system, light and dark appearance next to settings', async () => {
    setLocale('ru', false)
    setThemePreference('system', false)
    const wrapper = mount(App, {
      global: {
        stubs: {
          RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
          RouterView: { template: '<div />' },
        },
      },
    })

    const options = wrapper.findAll('.header-actions .theme-switch__option')
    expect(options.map((option) => option.attributes('title'))).toEqual([
      'Как в системе',
      'Светлая тема',
      'Тёмная тема',
    ])
    expect(options[0]?.attributes('aria-pressed')).toBe('true')

    await options[2]?.trigger('click')

    expect(themePreference.value).toBe('dark')
    expect(options[2]?.attributes('aria-pressed')).toBe('true')
    expect(options[0]?.attributes('aria-pressed')).toBe('false')
    expect(document.documentElement.dataset.theme).toBe('dark')

    setThemePreference('system', false)
  })
})

describe('App shell and the session', () => {
  it('offers sign out to a signed-in operator and ends the session on click', async () => {
    setLocale('ru', false)
    const { signOut } = await import('@/api/auth')
    const wrapper = mountApp()

    const button = wrapper.get('.header-actions .sign-out')
    expect(button.text()).toBe('Выйти')

    await button.trigger('click')
    await Promise.resolve()

    expect(signOut).toHaveBeenCalled()
    expect(routerReplace).toHaveBeenCalledWith({ name: 'login' })
  })

  it('hides the navigation shell on the sign-in page', () => {
    currentRoute.name = 'login'
    setSession({ authenticated: false, username: null, expiresAt: null })

    const wrapper = mountApp()

    expect(wrapper.find('.app-header').exists()).toBe(false)
    expect(wrapper.find('.sign-out').exists()).toBe(false)
  })

  it('does not offer sign out before anyone is signed in', () => {
    setSession({ authenticated: false, username: null, expiresAt: null })

    expect(mountApp().find('.sign-out').exists()).toBe(false)
  })
})

function mountApp() {
  return mount(App, {
    global: {
      stubs: {
        RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
        RouterView: { template: '<div />' },
      },
    },
  })
}
