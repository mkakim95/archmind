import { describe, expect, it } from 'vitest'

import {
  describeIndexingProgress,
  estimateRemainingMillis,
  isCancellableJob,
} from '@/lib/indexingProgress'
import { indexingJob } from './fixtures'

const STARTED_AT = '2026-07-21T09:01:00Z'
const NOW = Date.parse('2026-07-21T09:03:00Z')

describe('describeIndexingProgress', () => {
  it('reports the context pass on its own scale while it lasts', () => {
    const progress = describeIndexingProgress(
      indexingJob({
        status: 'RUNNING',
        startedAt: STARTED_AT,
        finishedAt: null,
        totalFiles: 800,
        processedFiles: 0,
        skippedFiles: 0,
        contextTotalFiles: 40,
        contextReadFiles: 10,
      }),
      NOW,
    )

    // Every file counter is still zero here. Reported against them the run reads as stuck, which
    // is the whole reason the pass has a scale of its own.
    expect(progress).toMatchObject({ phase: 'CONTEXT', step: 1, steps: 2, percent: 25 })
  })

  it('hands the report to the analysis pass once the context pass is done', () => {
    const progress = describeIndexingProgress(
      indexingJob({
        status: 'RUNNING',
        startedAt: STARTED_AT,
        finishedAt: null,
        totalFiles: 40,
        processedFiles: 8,
        skippedFiles: 1,
        deletedFiles: 1,
        contextTotalFiles: 40,
        contextReadFiles: 40,
      }),
      NOW,
    )

    expect(progress).toMatchObject({ phase: 'ANALYSIS', step: 2, steps: 2, percent: 25 })
  })

  it('says nothing about a job that is not running', () => {
    expect(describeIndexingProgress(indexingJob({ status: 'COMPLETED' }), NOW)).toBeNull()
    expect(describeIndexingProgress(null, NOW)).toBeNull()
  })

  it('withholds an estimate until the run has done enough to have a rate', () => {
    // Two files in three minutes says more about which files came first than about the run.
    expect(estimateRemainingMillis(2, 100, 180_000)).toBeNull()
    expect(estimateRemainingMillis(50, 100, 500)).toBeNull()
    expect(estimateRemainingMillis(100, 100, 60_000)).toBeNull()
    // Ten files a minute with ninety to go: an hour and a half, not a number to plan around,
    // but the two-minute case below is.
    expect(estimateRemainingMillis(10, 100, 60_000)).toBe(540_000)
    // A stalled run, or a browser clock that disagrees with the server's, produces a figure
    // nobody should act on.
    expect(estimateRemainingMillis(10, 10_000, 60_000)).toBeNull()
  })
})

describe('isCancellableJob', () => {
  it('offers to stop a run only while there is a run to stop', () => {
    expect(isCancellableJob(indexingJob({ status: 'ACCEPTED' }))).toBe(true)
    expect(isCancellableJob(indexingJob({ status: 'RUNNING' }))).toBe(true)
    expect(isCancellableJob(indexingJob({ status: 'RETRYABLE' }))).toBe(true)
    // Analysis is over by then: there is nothing left to interrupt.
    expect(isCancellableJob(indexingJob({ status: 'EMBEDDING_PENDING' }))).toBe(false)
    expect(isCancellableJob(indexingJob({ status: 'COMPLETED' }))).toBe(false)
    // Asking twice achieves nothing; the run stops at its next file either way.
    expect(isCancellableJob(indexingJob({ status: 'RUNNING', cancellationRequested: true })))
      .toBe(false)
  })
})
