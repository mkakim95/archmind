import { describe, expect, it } from 'vitest'

import pathAvailabilitySource from '../../../backend/src/main/java/kz/kazdream/archmind/linking/domain/PathAvailability.java?raw'
import projectionAvailabilitySource from '../../../backend/src/main/java/kz/kazdream/archmind/linking/domain/ProjectionAvailability.java?raw'
import { AVAILABILITY_STATUS_SETS } from '@/lib/projectionAvailability'

/**
 * The statuses this interface renders are the backend's own enum constants. Comparing one
 * frontend constant against another proves nothing, so these read the enums themselves: a status
 * added in Java fails here until the interface knows what to say about it.
 */
function backendConstants(source: string): string[] {
  // Constants run from the body's opening brace to whichever comes first: the semicolon that
  // starts the members, or the closing brace of an enum that declares none.
  const body = source.slice(source.indexOf('{') + 1)
  const declarations = body.split(';')[0]?.split('}')[0] ?? ''
  return declarations
    .split(',')
    .map((declaration) => declaration.trim().match(/^[A-Z][A-Z0-9_]*/)?.[0])
    .filter((constant): constant is string => Boolean(constant))
}

describe('availability contract', () => {
  it('reads the backend enums it claims to mirror', () => {
    expect(backendConstants(projectionAvailabilitySource)).toContain('READY')
    expect(backendConstants(pathAvailabilitySource)).toContain('NO_CONFIRMED_PATH')
  })

  it('knows every projection status the backend can report', () => {
    expect([...AVAILABILITY_STATUS_SETS.projection].sort()).toEqual(
      backendConstants(projectionAvailabilitySource).sort(),
    )
  })

  it('knows every path status the backend can report', () => {
    expect([...AVAILABILITY_STATUS_SETS.path].sort()).toEqual(
      backendConstants(pathAvailabilitySource).sort(),
    )
  })
})
