import { describe, expect, it } from 'vitest'

import { detectedProperties } from '@/lib/detectedProperties'

describe('detectedProperties', () => {
  it('appends the framework version to an arbitrary framework name', () => {
    expect(
      detectedProperties({
        language: 'C#',
        framework: 'Framework_With_Underscore',
        frameworkVersion: '9.0-preview.4',
        buildTool: 'MSBuild + custom targets',
      }),
    ).toEqual([
      { kind: 'language', value: 'C#' },
      { kind: 'framework', value: 'Framework_With_Underscore 9.0-preview.4' },
      { kind: 'buildTool', value: 'MSBuild + custom targets' },
    ])
  })

  it('omits missing and blank properties without showing a version separately', () => {
    expect(
      detectedProperties({
        language: null,
        framework: ' ',
        frameworkVersion: '3.5.14',
        buildTool: 'Gradle',
      }),
    ).toEqual([{ kind: 'buildTool', value: 'Gradle' }])
  })
})
