/**
 * WCAG contrast utilities (test-only, 16.13.8 methodology):
 * relative luminance per WCAG 2.x formula; rgba composited over card color
 * before computing; gradient midpoint = 50% sRGB channel mix of the endpoints.
 */

export interface Rgb {
  readonly r: number
  readonly g: number
  readonly b: number
}

export interface Rgba extends Rgb {
  readonly alpha: number
}

export function parseCssColor(value: string): Rgba {
  const hex = value.trim().match(/^#([0-9a-f]{3}|[0-9a-f]{6})$/i)
  if (hex) {
    const body = hex[1]
    const full = body.length === 3 ? [...body].map((c) => c + c).join('') : body
    const n = Number.parseInt(full, 16)
    return { r: (n >> 16) & 255, g: (n >> 8) & 255, b: n & 255, alpha: 1 }
  }
  const rgba = value.trim().match(/^rgba?\(\s*(\d+)[,\s]+(\d+)[,\s]+(\d+)(?:[,\s]+([\d.]+))?\s*\)$/i)
  if (rgba) {
    const alpha = rgba[4] === undefined ? 1 : Number(rgba[4])
    return { r: Number(rgba[1]), g: Number(rgba[2]), b: Number(rgba[3]), alpha }
  }
  throw new Error(`unparseable css color: ${value}`)
}

export function compositeOver(top: Rgba, under: Rgb): Rgb {
  return {
    r: top.r * top.alpha + under.r * (1 - top.alpha),
    g: top.g * top.alpha + under.g * (1 - top.alpha),
    b: top.b * top.alpha + under.b * (1 - top.alpha),
  }
}

/** 50% sRGB channel mix of two colors (gradient midpoint approximation). */
export function mixColors(a: Rgb, b: Rgb): Rgb {
  return {
    r: (a.r + b.r) / 2,
    g: (a.g + b.g) / 2,
    b: (a.b + b.b) / 2,
  }
}

export function relativeLuminance(color: Rgb): number {
  const channel = (raw: number): number => {
    const c = raw / 255
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4
  }
  const r = channel(color.r)
  const g = channel(color.g)
  const b = channel(color.b)
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

export function contrastRatio(a: Rgb, b: Rgb): number {
  const la = relativeLuminance(a)
  const lb = relativeLuminance(b)
  const lighter = Math.max(la, lb)
  const darker = Math.min(la, lb)
  return (lighter + 0.05) / (darker + 0.05)
}
