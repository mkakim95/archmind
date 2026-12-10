export type DiagramFormat = 'svg' | 'png' | 'mmd'

function download(blob: Blob, name: string) {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = name
  document.body.append(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

function standaloneSvg(svg: SVGSVGElement, width: number, height: number, background: string) {
  const copy = svg.cloneNode(true) as SVGSVGElement
  copy.style.removeProperty('max-width')
  copy.style.backgroundColor = background
  copy.setAttribute('width', String(width))
  copy.setAttribute('height', String(height))

  // Keep the host theme's architecture colours in the standalone image.
  const shapes = '.label-container, .label-container > *, .cluster rect, .cluster-label text'
  const originals = svg.querySelectorAll(shapes)
  copy.querySelectorAll<SVGElement>(shapes).forEach((shape, index) => {
    const styles = getComputedStyle(originals[index]!)
    for (const property of ['fill', 'stroke', 'stroke-dasharray']) {
      shape.style.setProperty(property, styles.getPropertyValue(property), 'important')
    }
  })
  copy.querySelectorAll('.archmind-edge-hit').forEach(hit => hit.remove())
  return new Blob([new XMLSerializer().serializeToString(copy)], { type: 'image/svg+xml;charset=utf-8' })
}

export async function exportDiagram(format: DiagramFormat, source: string, svg?: SVGSVGElement | null) {
  if (format === 'mmd') {
    download(new Blob([source], { type: 'text/plain;charset=utf-8' }), 'architecture-map.mmd')
    return
  }
  if (!svg) throw new Error('Diagram unavailable')
  const { width, height } = svg.viewBox.baseVal
  if (!(width > 0 && height > 0)) throw new Error('Diagram has no bounds')
  const background = getComputedStyle(document.documentElement).getPropertyValue('--panel').trim() || '#fff'
  const blob = standaloneSvg(svg, width, height, background)
  if (format === 'svg') {
    download(blob, 'architecture-map.svg')
    return
  }

  const url = URL.createObjectURL(blob)
  try {
    const image = new Image()
    image.src = url
    await image.decode()
    const canvas = document.createElement('canvas')
    const scale = Math.min(2, 8192 / Math.max(width, height), Math.sqrt(16_000_000 / (width * height)))
    canvas.width = Math.max(1, Math.round(width * scale))
    canvas.height = Math.max(1, Math.round(height * scale))
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('Canvas unavailable')
    ctx.fillStyle = background
    ctx.fillRect(0, 0, canvas.width, canvas.height)
    ctx.drawImage(image, 0, 0, canvas.width, canvas.height)
    const png = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/png'))
    if (!png) throw new Error('PNG unavailable')
    download(png, 'architecture-map.png')
  } finally {
    URL.revokeObjectURL(url)
  }
}
