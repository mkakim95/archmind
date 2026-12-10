import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'

import {
  cadenceForAttempts,
  POLL_ERROR_MAX_INTERVAL_MS,
  POLL_INTERVAL_MS,
  POLL_MAX_ATTEMPTS,
  pollBudgetMs,
  useBoundedPoll,
} from '@/composables/useBoundedPoll'

type Poller = ReturnType<typeof useBoundedPoll<string>>

function poller(
  poll: () => Promise<string>,
  shouldContinue: (value: string) => boolean,
  maxAttempts: number,
  /** null asks for the shared cadence instead of a fixed one. */
  intervalMs: number | null = 1,
): Poller {
  let created!: Poller
  mount(
    defineComponent({
      setup() {
        created = useBoundedPoll(poll, {
          intervalMs: intervalMs ?? undefined,
          maxAttempts,
          shouldContinue,
        })
        return () => null
      },
    }),
  )
  return created
}

function hide(hidden: boolean) {
  Object.defineProperty(document, 'visibilityState', {
    configurable: true,
    get: () => (hidden ? 'hidden' : 'visible'),
  })
  document.dispatchEvent(new Event('visibilitychange'))
}

describe('useBoundedPoll', () => {
  afterEach(() => {
    hide(false)
  })

  it('answers quickly at first and relaxes once nobody is reading every tick', () => {
    expect(cadenceForAttempts(0)).toBe(POLL_INTERVAL_MS)
    expect(POLL_INTERVAL_MS).toBe(2_000)
    // The first half minute is where a run visibly changes state; after that the same budget
    // buys hours instead of the half hour a fixed two-second poll could cover.
    expect(cadenceForAttempts(14)).toBe(2_000)
    expect(cadenceForAttempts(15)).toBe(5_000)
    expect(cadenceForAttempts(200)).toBe(10_000)
    expect(pollBudgetMs(POLL_MAX_ATTEMPTS)).toBeGreaterThan(2 * 60 * 60 * 1_000)
    expect(pollBudgetMs(15)).toBe(30 * 1_000)
  })

  it('reports giving up at its own limit, so the view can offer a manual refresh', async () => {
    const poll = vi.fn().mockResolvedValue('RUNNING')
    const running = poller(poll, () => true, 2)

    running.start()
    await vi.waitUntil(() => !running.running.value)

    expect(running.exhausted.value).toBe(true)
    expect(poll).toHaveBeenCalledTimes(2)
  })

  it('stays quiet when polling stops because the work finished', async () => {
    const poll = vi.fn().mockResolvedValue('COMPLETED')
    const finished = poller(poll, (value) => value !== 'COMPLETED', 2)

    finished.start()
    await flushPromises()

    expect(finished.running.value).toBe(false)
    expect(finished.exhausted.value).toBe(false)
    expect(poll).toHaveBeenCalledTimes(1)
  })

  it('stops asking while the tab is hidden and asks once on return', async () => {
    vi.useFakeTimers()
    try {
      const poll = vi.fn().mockResolvedValue('RUNNING')
      const running = poller(poll, () => true, POLL_MAX_ATTEMPTS)

      running.start()
      await flushPromises()
      expect(poll).toHaveBeenCalledTimes(1)

      hide(true)
      await vi.advanceTimersByTimeAsync(60_000)

      // A hidden tab has nobody to inform, and its budget is better spent when it returns.
      expect(running.paused.value).toBe(true)
      expect(poll).toHaveBeenCalledTimes(1)

      hide(false)
      await flushPromises()

      // Coming back shows the current state, not the one the operator left behind.
      expect(running.paused.value).toBe(false)
      expect(poll).toHaveBeenCalledTimes(2)
      running.stop()
    } finally {
      vi.useRealTimers()
    }
  })

  it('backs off an unreachable backend instead of asking at full rate', async () => {
    vi.useFakeTimers()
    try {
      const poll = vi.fn().mockRejectedValue(new Error('backend is down'))
      const failing = poller(poll, () => true, POLL_MAX_ATTEMPTS, null)

      failing.start()
      await flushPromises()
      expect(poll).toHaveBeenCalledTimes(1)

      // The second attempt waits twice the cadence, the third four times, and so on up to the
      // ceiling — a backend that is down is not helped by being asked every two seconds.
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
      expect(poll).toHaveBeenCalledTimes(1)
      await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
      expect(poll).toHaveBeenCalledTimes(2)

      await vi.advanceTimersByTimeAsync(POLL_ERROR_MAX_INTERVAL_MS * 4)
      expect(poll.mock.calls.length).toBeLessThan(8)
      failing.stop()
    } finally {
      vi.useRealTimers()
    }
  })
})
