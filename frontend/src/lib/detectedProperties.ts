export interface DetectedPropertySource {
  language: string | null
  framework: string | null
  frameworkVersion: string | null
  buildTool: string | null
}

export type DetectedPropertyKind =
  | 'language'
  | 'framework'
  | 'buildTool'

export interface DetectedProperty {
  kind: DetectedPropertyKind
  value: string
}

export function detectedProperties(source: DetectedPropertySource): DetectedProperty[] {
  const properties: DetectedProperty[] = []
  const framework = source.framework?.trim()
  const frameworkVersion = source.frameworkVersion?.trim()

  if (source.language?.trim()) {
    properties.push({ kind: 'language', value: source.language })
  }
  if (framework) {
    properties.push({
      kind: 'framework',
      value: frameworkVersion ? `${framework} ${frameworkVersion}` : framework,
    })
  }
  if (source.buildTool?.trim()) {
    properties.push({ kind: 'buildTool', value: source.buildTool })
  }

  return properties
}
