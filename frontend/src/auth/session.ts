import { computed, readonly, ref } from 'vue'

import { getSession, signIn as requestSignIn, signOut as requestSignOut } from '@/api/auth'
import { onUnauthorized } from '@/api/http'
import type { SessionView } from '@/api/types'

const ANONYMOUS: SessionView = { authenticated: false, username: null, expiresAt: null }

/** `null` until the backend has been asked once. */
const state = ref<SessionView | null>(null)

/** Deduplicates the probe when several guarded navigations start at once. */
let pending: Promise<SessionView> | null = null

export const session = readonly(state)
export const authenticated = computed(() => state.value?.authenticated === true)
export const signedInAs = computed(() => state.value?.username ?? null)

/**
 * The current session, asking the backend the first time and reusing the answer
 * afterwards. A refused probe is an answer too: it means nobody is signed in.
 */
export async function ensureSession(): Promise<SessionView> {
  if (state.value) return state.value
  if (!pending) {
    pending = getSession()
      .catch(() => ANONYMOUS)
      .then((view) => {
        state.value = view
        return view
      })
      .finally(() => {
        pending = null
      })
  }
  return pending
}

export async function signIn(username: string, password: string): Promise<SessionView> {
  const view = await requestSignIn(username, password)
  state.value = view
  return view
}

export async function signOut(): Promise<void> {
  try {
    await requestSignOut()
  } finally {
    // The cookie is gone either way; keeping a stale session on screen would be
    // the one outcome worse than a failed sign-out.
    state.value = ANONYMOUS
  }
}

/** Drops the remembered session without calling the backend. */
export function forgetSession(): void {
  state.value = ANONYMOUS
}

/** Test seam: lets a spec start from a known session state. */
export function setSession(view: SessionView | null): void {
  state.value = view
  pending = null
}

// Any request may be the one that finds the session gone; a single 401 anywhere
// is enough to send the interface back to the sign-in page.
onUnauthorized(forgetSession)
