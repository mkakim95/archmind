import { describe, expect, it } from 'vitest'

import {
  failureHint,
  failureReason,
  hasFileFailures,
  statusLabel,
  statusTone,
} from '@/lib/format'
import { indexingJob } from './fixtures'

describe('indexing status formatting', () => {
  it('presents superseded jobs as a neutral terminal outcome', () => {
    expect(statusLabel('SUPERSEDED')).toBe('Superseded')
    expect(statusTone('SUPERSEDED')).toBe('neutral')
  })

  it('explains a run stopped by too many unparseable files', () => {
    expect(failureReason('INDEXING_FILE_FAILURE_LIMIT')).toBe(
      'Too many files failed to parse, so indexing gave up on the run.',
    )
    expect(failureHint('INDEXING_FILE_FAILURE_LIMIT')).toContain('every failed file')
  })

  it('reports lost files independently of the job status', () => {
    expect(hasFileFailures(indexingJob({ status: 'COMPLETED', failedFiles: 3 }))).toBe(true)
    expect(hasFileFailures(indexingJob({ status: 'COMPLETED', failedFiles: 0 }))).toBe(false)
    expect(hasFileFailures(null)).toBe(false)
  })
})
