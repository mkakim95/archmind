import { computed, readonly, ref } from 'vue'

export const DEFAULT_THEME = 'system' as const
/** What the operator chose. `system` follows the OS appearance setting. */
export type ThemePreference = 'light' | 'dark' | 'system'
/** What the interface actually paints. */
export type ResolvedTheme = 'light' | 'dark'

const STORAGE_KEY = 'archmind.theme'
const DARK_QUERY = '(prefers-color-scheme: dark)'

const preferenceState = ref<ThemePreference>(readStoredPreference())
const systemState = ref<ResolvedTheme>(readSystemTheme())

export const themePreference = readonly(preferenceState)
export const resolvedTheme = computed<ResolvedTheme>(() =>
  preferenceState.value === 'system' ? systemState.value : preferenceState.value,
)

export function setThemePreference(preference: ThemePreference, persist = true): void {
  preferenceState.value = preference
  applyResolvedTheme()
  if (!persist) return
  const storage = browserStorage()
  if (preference === DEFAULT_THEME) storage?.removeItem(STORAGE_KEY)
  else storage?.setItem(STORAGE_KEY, preference)
}

export function useTheme() {
  return { themePreference, resolvedTheme, setThemePreference }
}

/**
 * Keeps `system` in step with the OS while the tab stays open. Listening always,
 * rather than only under the `system` preference, keeps the resolved value correct
 * the moment the operator switches back to it.
 */
export function watchSystemTheme(): () => void {
  const query = mediaQuery()
  if (!query) return () => {}

  const onChange = (event: MediaQueryListEvent) => {
    systemState.value = event.matches ? 'dark' : 'light'
    applyResolvedTheme()
  }
  query.addEventListener('change', onChange)
  return () => query.removeEventListener('change', onChange)
}

/**
 * Mirrors the resolved theme onto the document so CSS variables and native
 * controls (scrollbars, form widgets) switch together. `index.html` runs the
 * same assignment before first paint to avoid a flash of the wrong theme.
 */
function applyResolvedTheme(): void {
  if (typeof document === 'undefined') return
  const theme = resolvedTheme.value
  document.documentElement.dataset.theme = theme
  document.documentElement.style.colorScheme = theme
}

function readStoredPreference(): ThemePreference {
  const stored = browserStorage()?.getItem(STORAGE_KEY)
  return stored === 'light' || stored === 'dark' ? stored : DEFAULT_THEME
}

function readSystemTheme(): ResolvedTheme {
  return mediaQuery()?.matches ? 'dark' : 'light'
}

function mediaQuery(): MediaQueryList | null {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return null
  return window.matchMedia(DARK_QUERY)
}

function browserStorage(): Storage | null {
  if (import.meta.env.MODE === 'test') return null
  if (typeof window === 'undefined') return null
  try {
    return (window as Window & { localStorage?: Storage }).localStorage ?? null
  } catch {
    return null
  }
}

applyResolvedTheme()
