import {
  PATH_AVAILABILITIES,
  PROJECTION_AVAILABILITIES,
  type PathAvailability,
  type ProjectionAvailability,
} from '@/api/types'
import type { MessageKey } from '@/i18n'

export const PROJECTION_AVAILABILITY_MESSAGE_KEYS: Record<ProjectionAvailability, MessageKey> = {
  READY: 'projection.ready',
  NOT_BUILT: 'projection.notBuilt',
  REINDEX_REQUIRED: 'projection.reindexRequired',
  PENDING: 'projection.pending',
  FAILED: 'projection.failed',
}

export const PATH_AVAILABILITY_MESSAGE_KEYS: Record<PathAvailability, MessageKey> = {
  READY: 'path.ready',
  NOT_BUILT: 'path.notBuilt',
  REINDEX_REQUIRED: 'path.reindexRequired',
  PENDING: 'path.pending',
  FAILED: 'path.failed',
  SELECTION_TOO_NARROW: 'path.selectionTooNarrow',
  NO_CONFIRMED_PATH: 'path.noConfirmedPath',
}

/**
 * Every status the backend can report, checked against the Java enums themselves by
 * `availabilityContract.spec.ts` and against the copy above by `i18n.spec.ts`.
 */
export const AVAILABILITY_STATUS_SETS = {
  projection: PROJECTION_AVAILABILITIES,
  path: PATH_AVAILABILITIES,
} as const

/**
 * The message a projection status has to announce, or `null` when it has nothing to say. A
 * ready projection is the normal state and reads as noise once every service carries it, so
 * only the states that hold facts back are worth a line.
 *
 * The status arrives from the backend as an open string: the enum there can gain a value this
 * build has never seen. An unrecognized status still means "not ready", and saying so is safer
 * than claiming a state we cannot name.
 */
export function projectionAvailabilityMessageKey(
  availability: string | null | undefined,
): MessageKey | null {
  if (!availability || availability === 'READY') return null
  return (
    PROJECTION_AVAILABILITY_MESSAGE_KEYS[availability as ProjectionAvailability] ??
    'projection.unknown'
  )
}

/** The path-search counterpart of {@link projectionAvailabilityMessageKey}. */
export function pathAvailabilityMessageKey(
  availability: string | null | undefined,
): MessageKey | null {
  if (!availability || availability === 'READY') return null
  return PATH_AVAILABILITY_MESSAGE_KEYS[availability as PathAvailability] ?? 'path.unknown'
}
