import type { IndexingJob, IndexingJobStatus } from '@/api/types'

/** Statuses a job passes through while it still has work ahead of it. */
export const ACTIVE_JOB_STATUSES: ReadonlySet<IndexingJobStatus> = new Set([
  'ACCEPTED',
  'RUNNING',
  'EMBEDDING_PENDING',
  'RETRYABLE',
])

/** Statuses whose run can still be stopped. Embedding is past the point of stopping anything. */
const CANCELLABLE_STATUSES: ReadonlySet<IndexingJobStatus> = new Set([
  'ACCEPTED',
  'RUNNING',
  'RETRYABLE',
])

/**
 * A full index reads the repository once before it analyzes anything. The two passes move
 * different counters, so a single bar carrying both would run to the end and start over; naming
 * the phase is what makes that second start legible.
 */
export type IndexingPhase = 'CONTEXT' | 'ANALYSIS'

export interface IndexingProgressView {
  phase: IndexingPhase
  /** Which pass of how many this is, so a bar that restarts explains itself. */
  step: number
  steps: number
  percent: number
  completed: number
  total: number
  /** Milliseconds left in this phase, or null while too little has happened to guess. */
  remainingMillis: number | null
}

/** Files an analysis pass has finished with, whatever became of them. */
export function completedFiles(job: IndexingJob): number {
  return job.processedFiles + job.skippedFiles + job.deletedFiles + job.failedFiles
}

export function isActiveJob(job: IndexingJob | null | undefined): boolean {
  return Boolean(job && ACTIVE_JOB_STATUSES.has(job.status))
}

export function isCancellableJob(job: IndexingJob | null | undefined): boolean {
  return Boolean(job && CANCELLABLE_STATUSES.has(job.status) && !job.cancellationRequested)
}

/**
 * What a run is doing right now, or null before it has discovered anything to do.
 *
 * <p>The context pass owns the report while it lasts: it moves no file counter, so a run reading
 * a large repository would otherwise be indistinguishable from one stuck at zero.
 */
export function describeIndexingProgress(
  job: IndexingJob | null | undefined,
  now: number = Date.now(),
): IndexingProgressView | null {
  if (!job || !ACTIVE_JOB_STATUSES.has(job.status)) return null
  const startedAt = job.startedAt ? Date.parse(job.startedAt) : Number.NaN
  const elapsedMillis = Number.isNaN(startedAt) ? null : Math.max(0, now - startedAt)
  // A context pass is always followed by the analysis pass, so both are reported as two steps.
  const steps = job.contextTotalFiles > 0 ? 2 : 1
  if (job.contextTotalFiles > 0 && job.contextReadFiles < job.contextTotalFiles) {
    return phase(
      'CONTEXT',
      1,
      steps,
      job.contextReadFiles,
      job.contextTotalFiles,
      elapsedMillis,
    )
  }
  if (job.totalFiles <= 0) return null
  return phase('ANALYSIS', steps, steps, completedFiles(job), job.totalFiles, elapsedMillis)
}

function phase(
  name: IndexingPhase,
  step: number,
  steps: number,
  completed: number,
  total: number,
  elapsedMillis: number | null,
): IndexingProgressView {
  return {
    phase: name,
    step,
    steps,
    percent: total > 0 ? Math.min(100, Math.round((completed / total) * 100)) : 0,
    completed,
    total,
    remainingMillis: estimateRemainingMillis(completed, total, elapsedMillis),
  }
}

/** Below this, a rate says more about when the run happened to start than about its speed. */
const ETA_MINIMUM_FILES = 5
const ETA_MINIMUM_ELAPSED_MS = 3_000
/**
 * Beyond this the estimate stops being information. It is reached by a run that has genuinely
 * stalled, or by a browser clock that disagrees with the server's, and in both cases saying
 * nothing is more honest than a number nobody should plan around.
 */
const ETA_MAXIMUM_MS = 6 * 60 * 60 * 1_000

/**
 * How much longer this phase should take at the rate it has managed so far.
 *
 * <p>An estimate is withheld until the run has done enough for a rate to mean anything: the first
 * files of a repository are the slowest, and a countdown that starts at an hour and collapses to a
 * minute is worse than no countdown. For the analysis pass the elapsed time still includes the
 * context pass, so the estimate errs long rather than promising an early finish.
 */
export function estimateRemainingMillis(
  completed: number,
  total: number,
  elapsedMillis: number | null,
): number | null {
  if (elapsedMillis == null || elapsedMillis < ETA_MINIMUM_ELAPSED_MS) return null
  if (completed < ETA_MINIMUM_FILES || completed >= total) return null
  const millisPerFile = elapsedMillis / completed
  const remaining = Math.round((total - completed) * millisPerFile)
  return remaining > ETA_MAXIMUM_MS ? null : remaining
}
