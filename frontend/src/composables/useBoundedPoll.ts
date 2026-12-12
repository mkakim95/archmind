import { onBeforeUnmount, ref } from 'vue'

/** How fast a freshly started poll asks again, so a short job still feels immediate. */
export const POLL_INTERVAL_MS = 2_000
/**
 * How the cadence relaxes the longer the work runs.
 *
 * <p>The first half minute is where an operator is actually watching: a queued job turns into a
 * running one, file counters appear, a short incremental index finishes. After that nobody reads
 * every tick, and asking three hundred times more is only load. Each step names the attempt it
 * takes over from.
 */
export const POLL_BACKOFF_STEPS: ReadonlyArray<{ fromAttempt: number; intervalMs: number }> = [
  { fromAttempt: 0, intervalMs: POLL_INTERVAL_MS },
  { fromAttempt: 15, intervalMs: 5_000 },
  { fromAttempt: 45, intervalMs: 10_000 },
]
/**
 * How many requests one live view may spend. With the cadence above this covers more than two
 * hours, which a full index of a large repository can need, at a fraction of the requests a fixed
 * two-second poll would have spent on the first half hour alone.
 */
export const POLL_MAX_ATTEMPTS = 900
/** The longest an unreachable backend is left alone between attempts. */
export const POLL_ERROR_MAX_INTERVAL_MS = 30_000

/** The cadence a poll on the shared backoff uses at a given number of attempts. */
export function cadenceForAttempts(attempts: number): number {
  return POLL_BACKOFF_STEPS.reduce(
    (chosen, step) => (attempts >= step.fromAttempt ? step.intervalMs : chosen),
    POLL_INTERVAL_MS,
  )
}

/** How long the shared cadence keeps polling before it gives up, in milliseconds. */
export function pollBudgetMs(maxAttempts = POLL_MAX_ATTEMPTS): number {
  let budget = 0
  for (let attempt = 0; attempt < maxAttempts; attempt++) {
    budget += cadenceForAttempts(attempt)
  }
  return budget
}

export interface BoundedPollOptions<T> {
  intervalMs?: number
  maxAttempts?: number
  shouldContinue: (value: T) => boolean
  onValue?: (value: T) => void
  onError?: (error: unknown) => void
}

export function useBoundedPoll<T>(
  poll: () => Promise<T>,
  options: BoundedPollOptions<T>,
) {
  const running = ref(false)
  const attempts = ref(0)
  /** True when polling stopped at its own limit rather than because the work finished. */
  const exhausted = ref(false)
  /** True while the tab is hidden: the work continues on the server, nobody is reading. */
  const paused = ref(false)
  /** A caller that names its own cadence keeps it; everyone else rides the shared backoff. */
  const fixedIntervalMs = options.intervalMs
  const maxAttempts = options.maxAttempts ?? POLL_MAX_ATTEMPTS
  let timer: ReturnType<typeof setTimeout> | undefined
  let generation = 0
  let consecutiveErrors = 0

  function clearTimer() {
    if (timer !== undefined) {
      clearTimeout(timer)
      timer = undefined
    }
  }

  function stop() {
    generation += 1
    running.value = false
    paused.value = false
    clearTimer()
  }

  function giveUp() {
    exhausted.value = true
    stop()
  }

  /**
   * The wait before the next attempt: the cadence for how long this poll has already run, pushed
   * out while the backend keeps failing so an outage is not hammered at full rate.
   */
  function nextIntervalMs(): number {
    const cadence = fixedIntervalMs ?? cadenceForAttempts(attempts.value)
    if (consecutiveErrors === 0) return cadence
    return Math.min(cadence * 2 ** consecutiveErrors, POLL_ERROR_MAX_INTERVAL_MS)
  }

  function schedule(currentGeneration: number) {
    clearTimer()
    if (!running.value || paused.value || currentGeneration !== generation) return
    timer = setTimeout(() => void tick(currentGeneration), nextIntervalMs())
  }

  async function tick(currentGeneration: number) {
    if (!running.value || paused.value || currentGeneration !== generation) return
    attempts.value += 1
    try {
      const value = await poll()
      if (!running.value || currentGeneration !== generation) return
      consecutiveErrors = 0
      options.onValue?.(value)
      if (!options.shouldContinue(value)) {
        stop()
        return
      }
    } catch (error) {
      if (!running.value || currentGeneration !== generation) return
      consecutiveErrors += 1
      options.onError?.(error)
    }
    if (attempts.value >= maxAttempts) {
      giveUp()
      return
    }
    schedule(currentGeneration)
  }

  /**
   * Returns a running poll to its opening cadence.
   *
   * <p>The backoff assumes nothing has happened for a while. Something happening is exactly when
   * that assumption stops holding, so the caller can take the poll back to the top without
   * restarting it and losing the request already in flight.
   */
  function reset() {
    attempts.value = 0
    exhausted.value = false
    consecutiveErrors = 0
  }

  function start() {
    stop()
    attempts.value = 0
    exhausted.value = false
    consecutiveErrors = 0
    running.value = true
    const currentGeneration = generation
    if (hidden()) {
      paused.value = true
      return
    }
    void tick(currentGeneration)
  }

  /**
   * Follows the tab in and out of view.
   *
   * <p>A hidden tab has nobody to inform, and a poll left running in one spends its whole budget
   * on answers no one reads — so it stops, and asks once immediately on return instead of showing
   * whatever the state was when the operator looked away.
   */
  function handleVisibilityChange() {
    if (!running.value) return
    if (hidden()) {
      paused.value = true
      clearTimer()
      return
    }
    if (!paused.value) return
    paused.value = false
    // An in-flight request from before suspension must not overwrite this fresh sample.
    generation += 1
    void tick(generation)
  }

  function hidden(): boolean {
    return typeof document !== 'undefined' && document.visibilityState === 'hidden'
  }

  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', handleVisibilityChange)
  }

  onBeforeUnmount(() => {
    stop()
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', handleVisibilityChange)
    }
  })

  return { attempts, exhausted, paused, running, reset, start, stop }
}
