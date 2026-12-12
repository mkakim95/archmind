import type { SourceProvider } from '@/api/types'
import { locale, t, type MessageKey } from '@/i18n'

const LOCALIZED_STATUSES = new Set([
  'ACCEPTED',
  'RUNNING',
  'EMBEDDING_PENDING',
  'RETRYABLE',
  'COMPLETED',
  'SUPERSEDED',
  'SUCCEEDED',
  'FAILED',
  'CANCELLED',
  'NOT_INDEXED',
  'PENDING',
])

export type StatusTone = 'neutral' | 'info' | 'success' | 'danger' | 'warning'

export function statusLabel(status: string | null | undefined): string {
  if (!status) return t('common.unknown')
  if (LOCALIZED_STATUSES.has(status)) return t(`format.status.${status}` as MessageKey)
  return locale.value === 'ru' ? t('common.unknown') : status.toLowerCase().replaceAll('_', ' ')
}

export function statusTone(status: string | null | undefined): StatusTone {
  switch (status) {
    case 'COMPLETED':
    case 'SUCCEEDED':
      return 'success'
    case 'FAILED':
      return 'danger'
    case 'RUNNING':
    case 'EMBEDDING_PENDING':
      return 'info'
    case 'ACCEPTED':
    case 'PENDING':
    case 'RETRYABLE':
      return 'warning'
    // A run that ended without a verdict on the repository: nothing failed, nothing was learned.
    case 'SUPERSEDED':
    case 'CANCELLED':
      return 'neutral'
    default:
      return 'neutral'
  }
}

// A cancellation is a decision, not a failure: it has no cause to explain and no detail to read,
// so its badge stays quiet instead of opening a dialog that would have nothing to say.
const FAILURE_STATUSES = new Set(['FAILED', 'RETRYABLE'])

const EXPLAINED_FAILURES = new Set([
  'SOURCE_PROJECT_NOT_FOUND',
  'SOURCE_BRANCH_NOT_FOUND',
  'SOURCE_FILE_NOT_FOUND',
  'SOURCE_ACCESS_DENIED',
  'SOURCE_INVALID_REQUEST',
  'SOURCE_MALFORMED_RESPONSE',
  'SOURCE_PROVIDER_UNAVAILABLE',
  'SOURCE_ADMISSION_DELAY',
  'SOURCE_RATE_LIMITED',
  'SOURCE_TRANSIENT_FAILURE',
  'RETRYABLE_INDEXING_FAILURE',
  'RETRYABLE_DATABASE_FAILURE',
  'INDEXING_FAILURE',
  'INDEXING_FILE_FAILURE_LIMIT',
  'EMBEDDING_FAILED',
])

/** True for statuses whose details are worth opening, i.e. a job that failed or was stopped. */
export function isFailureStatus(status: string | null | undefined): boolean {
  return Boolean(status && FAILURE_STATUSES.has(status))
}

/**
 * True when a job lost individual files. Indexing isolates a file an analyzer cannot read and
 * carries on, so a job reaches a successful status while part of the repository is missing from
 * the index. Such a job says nothing through its status and has to be surfaced by its counter.
 */
export function hasFileFailures(
  job: { failedFiles: number } | null | undefined,
): boolean {
  return Boolean(job && job.failedFiles > 0)
}

/** `INDEXING_FAILURE:IllegalStateException` carries the exception type after the colon. */
export function failureCode(summary: string | null | undefined): string {
  return summary ? (summary.split(':')[0] ?? '') : ''
}

export function failureDetail(summary: string | null | undefined): string {
  const [, detail] = summary ? summary.split(':') : []
  return detail ?? ''
}

export function failureReason(summary: string | null | undefined): string {
  const code = failureCode(summary)
  if (!EXPLAINED_FAILURES.has(code)) return t('failure.reason.UNKNOWN')
  return t(`failure.reason.${code}` as MessageKey)
}

export function failureHint(summary: string | null | undefined): string {
  const code = failureCode(summary)
  if (!EXPLAINED_FAILURES.has(code)) return t('failure.hint.UNKNOWN')
  return t(`failure.hint.${code}` as MessageKey)
}

export function formatDuration(millis: number | null | undefined): string {
  if (millis == null || millis < 0) return '—'
  if (millis < 1000) return t('format.durationMillis', { millis })
  const seconds = Math.round(millis / 1000)
  if (seconds < 60) return t('format.durationSeconds', { seconds })
  // A full index of a large repository runs for hours, and "184 min" is a number the reader has
  // to convert before it means anything.
  if (seconds >= 3600) {
    return t('format.durationHours', {
      hours: Math.floor(seconds / 3600),
      minutes: Math.floor((seconds % 3600) / 60),
    })
  }
  return t('format.durationMinutes', { minutes: Math.floor(seconds / 60), seconds: seconds % 60 })
}

export function shortSha(sha: string | null | undefined): string {
  return sha ? sha.slice(0, 10) : t('common.notIndexed')
}

export function providerLabel(provider: SourceProvider | null | undefined): string {
  switch (provider) {
    case 'GITHUB':
      return 'GitHub'
    case 'GITEA':
      return 'Gitea'
    default:
      return 'GitLab'
  }
}

export function formatDateTime(value: string | null | undefined): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return new Intl.DateTimeFormat(locale.value === 'ru' ? 'ru-RU' : 'en-US', {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(date)
}

export function lineRange(start: number, end: number): string {
  return start === end
    ? t('format.line', { start })
    : t('format.lines', { start, end })
}

export function confidenceLabel(confidence: number): string {
  return t('format.confidence', { percent: Math.round(confidence * 100) })
}

export function isSafeHttpUrl(value: string): boolean {
  try {
    const parsed = new URL(value)
    return parsed.protocol === 'https:' || parsed.protocol === 'http:'
  } catch {
    return false
  }
}
